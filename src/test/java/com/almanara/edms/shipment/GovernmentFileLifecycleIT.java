package com.almanara.edms.shipment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.io.ByteArrayInputStream;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.web.multipart.MultipartFile;

import com.almanara.edms.file.dto.FileUploadResponse;
import com.almanara.edms.file.service.FileStorageService;
import com.almanara.edms.shipment.service.GovernmentFileStorageCleanupService;
import com.almanara.edms.shipment.service.GovernmentFileStorageCleanupService.UploadIntent;
import com.almanara.edms.shipment.service.GovernmentFileStorageCleanupWorker;
import com.almanara.edms.support.EdmsApiIntegrationTest;

import tools.jackson.databind.JsonNode;

/**
 * Government Files lifecycle and failure matrix (GF-01..GF-04; owner decisions 2026-10-31: no retention gate, Shipment
 * purge removes all files, durable object cleanup) over real HTTP, the real security chain, real PostgreSQL
 * transactions and row locks, and the real (local file system) object store. Store failures are injected through a
 * spy; database failures are real PostgreSQL errors raised by triggers on the disposable database. Requests hand their
 * cleanups to the worker after the commit, and the tests wait for it ({@link #awaitCleanups}); the worker's own poll
 * is pushed out of the way and the due cleanups are run explicitly ({@code retryDue}). An object an upload wrote is
 * deleted, then verified gone ({@code verify-delay}), so its cleanup completes on the attempt after the delete. This
 * does not exercise Cloudflare R2 itself.
 */
@TestPropertySource(properties = { "app.government-files.storage-cleanup.poll-initial-delay=24h",
        "app.government-files.storage-cleanup.retention-initial-delay=24h" })
class GovernmentFileLifecycleIT extends EdmsApiIntegrationTest {

    private static final String FAIL_MARKER = "IT-GF-FAIL-INSERT";
    private static final String FAIL_PURGE_VESSEL = "IT-GF-FAIL-SHIPMENT-DELETE";
    private static final byte[] CONTENT = "%PDF-1.4\ngovernment file content".getBytes(StandardCharsets.UTF_8);

    @MockitoSpyBean
    FileStorageService storage;

    @Autowired
    GovernmentFileStorageCleanupService storageCleanups;

    @Autowired
    GovernmentFileStorageCleanupWorker cleanupWorker;

    @Autowired
    DataSource dataSource;

    private static JdbcCleanup cleanup;

    private record JdbcCleanup(org.springframework.jdbc.core.JdbcTemplate jdbc) {
    }

    @AfterAll
    static void dropTriggers() {
        if (cleanup != null) {
            cleanup.jdbc().execute("drop trigger if exists it_gf_fail_insert on edms.government_files");
            cleanup.jdbc().execute("drop function if exists edms.it_gf_fail_insert()");
            cleanup.jdbc().execute("drop trigger if exists it_gf_fail_shipment_delete on edms.shipments");
            cleanup.jdbc().execute("drop function if exists edms.it_gf_fail_shipment_delete()");
        }
    }

    // ------------------------------------------------------------------ fixtures

    private UUID createShipment() throws Exception {
        return createShipment("IT GF VESSEL");
    }

    private UUID createShipment(String vessel) throws Exception {
        Response customer = post("/customers", Map.of("companyName", "IT GF Customer " + UUID.randomUUID()));
        customer.expect(201);
        HashMap<String, Object> body = new HashMap<>();
        body.put("customerId", customer.body().get("id").asString());
        body.put("vessel", vessel);
        body.put("blNumber", "BL-" + UUID.randomUUID().toString().substring(0, 8));
        body.put("status", "PLANNED");
        Response shipment = post("/shipments", body);
        shipment.expect(201);
        return UUID.fromString(shipment.body().get("id").asString());
    }

    private String files(UUID shipment) {
        return "/shipments/" + shipment + "/government-files";
    }

    private Response upload(UUID shipment, String name, String description) throws Exception {
        return postMultipart(files(shipment), Map.of("description", description), name, CONTENT);
    }

    private UUID uploaded(UUID shipment, String name) throws Exception {
        Response r = upload(shipment, name, "it");
        r.expect(200);
        return UUID.fromString(r.body().get("id").asString());
    }

    private String keyOf(UUID file) {
        return jdbc.queryForObject("select storage_key from edms.government_files where id = ?", String.class, file);
    }

    private int rows(UUID shipment) {
        return jdbc.queryForObject("select count(*) from edms.government_files where shipment_id = ?", Integer.class,
                shipment);
    }

    private boolean rowExists(UUID file) {
        return jdbc.queryForObject("select count(*) from edms.government_files where id = ?", Integer.class, file) == 1;
    }

    private boolean shipmentExists(UUID shipment) {
        return jdbc.queryForObject("select count(*) from edms.shipments where id = ?", Integer.class, shipment) == 1;
    }

    private boolean active(UUID file) {
        return jdbc.queryForObject("select is_active from edms.government_files where id = ?", Boolean.class, file);
    }

    /** status:outcome:attempts:reason of the durable cleanups of one object. */
    private List<String> cleanupsOf(String storageKey) {
        return jdbc.queryForList("select status || ':' || coalesce(outcome, '-') || ':' || attempts || ':' || reason "
                + "from edms.government_file_storage_cleanups where storage_key = ? order by created_at", String.class,
                storageKey);
    }

    private int cleanupsOfShipment(UUID shipment) {
        return jdbc.queryForObject("select count(*) from edms.government_file_storage_cleanups where shipment_id = ?",
                Integer.class, shipment);
    }

    private List<String> auditActions(String entityType, Object entityId) {
        return jdbc.queryForList("select action from edms.audit_logs where entity_type = ? and entity_id = ? "
                + "order by created_at, action", String.class, entityType, entityId.toString());
    }

    /** The new_value of the only audit row of this kind, parsed. */
    private JsonNode auditDetails(String entityType, Object entityId, String action) throws Exception {
        List<String> values = jdbc.queryForList("select new_value from edms.audit_logs where entity_type = ? "
                + "and entity_id = ? and action = ?", String.class, entityType, entityId.toString(), action);
        assertThat(values).as(entityType + " " + action).hasSize(1);
        return json.readTree(values.get(0));
    }

    private void makeCleanupsDue() {
        jdbc.update("update edms.government_file_storage_cleanups set next_attempt_at = now() - interval '1 second' "
                + "where status <> 'COMPLETED'");
    }

    /** Waits until the worker has run every cleanup a request handed to it. */
    private void awaitCleanups() throws InterruptedException {
        assertThat(cleanupWorker.awaitIdle(Duration.ofSeconds(30))).as("cleanup worker idle").isTrue();
    }

    /** Runs the next step of every open cleanup (an upload object: delete, then verify), as the poll would. */
    private void runDueCleanups() {
        makeCleanupsDue();
        // each attempt moves its cleanup out of the due set, so this ends; batches may hold other tests' leftovers
        for (int batch = 0; batch < 50 && !storageCleanups.dueIds(1).isEmpty(); batch++) {
            storageCleanups.retryDue();
        }
    }

    private Instant nextAttemptOf(String storageKey) {
        return jdbc.queryForObject("select next_attempt_at from edms.government_file_storage_cleanups "
                + "where storage_key = ? and status <> 'COMPLETED'", java.sql.Timestamp.class, storageKey).toInstant();
    }

    /** Records every storage key the real store returns, so a test can follow an object a request created. */
    private List<String> recordUploadedKeys() {
        List<String> keys = new CopyOnWriteArrayList<>();
        doAnswer(invocation -> {
            FileUploadResponse response = (FileUploadResponse) invocation.callRealMethod();
            keys.add(response.storageKey());
            return response;
        }).when(storage).uploadFileToKey(any(MultipartFile.class), anyString());
        return keys;
    }

    private String userWithoutPermissions() throws Exception {
        String username = "it_gf_noperm_" + UUID.randomUUID().toString().substring(0, 8);
        String password = "It-GfNoPerm-Passw0rd!";
        jdbc.update("insert into edms.users(id, username, email, password_hash, full_name) values (?,?,?,?,?)",
                UUID.randomUUID(), username, username + "@example.invalid", passwordEncoder.encode(password),
                "No permissions");
        return login(username, password);
    }

    // ------------------------------------------------------------------ GF-01: upload, names, failures

    @Test
    void successfulUploadStoresTheRowAndTheObjectAndIsAuditedWithoutTheName() throws Exception {
        UUID shipment = createShipment();
        UUID file = uploaded(shipment, "certificate.pdf");

        assertThat(active(file)).isTrue();
        assertThat(storage.fileExists(keyOf(file))).isTrue();
        HttpResponse<byte[]> download = getBytes(files(shipment) + "/" + file + "/download");
        assertThat(download.statusCode()).isEqualTo(200);
        assertThat(download.body()).isEqualTo(CONTENT);

        JsonNode details = auditDetails("GovernmentFile", file, "UPLOAD");
        assertThat(details.get("shipmentId").asString()).isEqualTo(shipment.toString());
        assertThat(details.get("governmentFileId").asString()).isEqualTo(file.toString());
        assertThat(details.get("fileType").asString()).isEqualTo("PDF");
        assertThat(details.get("fileSize").asLong()).isEqualTo(CONTENT.length);
        assertThat(details.toString()).doesNotContain("certificate").doesNotContain(keyOf(file));
        assertThat(jdbc.queryForObject("select user_name from edms.audit_logs where entity_id = ? and action = 'UPLOAD'",
                String.class, file.toString())).isEqualTo(ADMIN_USER);
        // M1: the upload intent was removed in the transaction that committed the row
        assertThat(cleanupsOf(keyOf(file))).as("no cleanup left for a committed upload").isEmpty();

        // a committed upload stays downloadable whatever the cleanup does later
        runDueCleanups();
        assertThat(storage.fileExists(keyOf(file))).isTrue();
        assertThat(getBytes(files(shipment) + "/" + file + "/download").body()).isEqualTo(CONTENT);
    }

    /** F1: the object is read after the file's read-only transaction, so no connection is held during the store call. */
    @Test
    void aDownloadReadsTheStoreOutsideAnyTransaction() throws Exception {
        UUID shipment = createShipment();
        UUID file = uploaded(shipment, "download.pdf");
        java.util.concurrent.atomic.AtomicBoolean inTransaction = new java.util.concurrent.atomic.AtomicBoolean(true);
        doAnswer(invocation -> {
            inTransaction.set(org.springframework.transaction.support.TransactionSynchronizationManager
                    .isActualTransactionActive());
            return invocation.callRealMethod();
        }).when(storage).downloadFile(anyString());

        HttpResponse<byte[]> download = getBytes(files(shipment) + "/" + file + "/download");

        assertThat(download.statusCode()).isEqualTo(200);
        assertThat(download.body()).isEqualTo(CONTENT);
        verify(storage).downloadFile(keyOf(file));
        assertThat(inTransaction.get()).as("no transaction, so no connection, during the store call").isFalse();
        // the shipment scope and the soft-delete rule still apply before the store is called
        assertThat(getBytes(files(createShipment()) + "/" + file + "/download").statusCode()).isEqualTo(404);
    }

    /**
     * L1: a file the store would refuse is refused before anything is recorded or stored: no upload intent, no
     * audit row, no key, no write and no delete.
     */
    @Test
    void aFileTheStoreRefusesIsRefusedBeforeAnythingIsRecorded() throws Exception {
        UUID shipment = createShipment();

        assertThat(postMultipart(files(shipment), Map.of("description", "it"), "page.html", "text/html", CONTENT)
                .status()).as("content type outside the allow-list").isEqualTo(400);
        assertThat(postMultipart(files(shipment), Map.of("description", "it"), "empty.pdf", "application/pdf",
                new byte[0]).status()).as("empty file").isEqualTo(400);

        verify(storage, never()).newStorageKey(anyString(), anyString());
        verify(storage, never()).uploadFileToKey(any(MultipartFile.class), anyString());
        verify(storage, never()).deleteFile(anyString());
        assertThat(rows(shipment)).isZero();
        assertThat(cleanupsOfShipment(shipment)).as("no upload intent").isZero();
        assertThat(jdbc.queryForObject("select count(*) from edms.audit_logs where entity_type = 'GovernmentFile' "
                + "and new_value like ?", Integer.class, "%" + shipment + "%")).as("no audit").isZero();
    }

    @Test
    void invalidNamesAreRefusedBeforeAnythingIsStored() throws Exception {
        UUID shipment = createShipment();
        for (String name : new String[] { "a<b>.pdf", "a|b.pdf", "a:b.pdf", "a?b.pdf", "a*b.pdf", "..", ".",
                "x".repeat(252) + ".pdf", "tab\tname.pdf" }) {
            Response r = upload(shipment, name, "it");
            assertThat(r.status()).as(name).isEqualTo(400);
        }
        verify(storage, never()).newStorageKey(anyString(), anyString());
        verify(storage, never()).uploadFileToKey(any(MultipartFile.class), anyString());
        verify(storage, never()).uploadFile(any(MultipartFile.class), anyString());
        assertThat(rows(shipment)).isZero();
        assertThat(cleanupsOfShipment(shipment)).as("no upload intent").isZero();
    }

    @Test
    void aClientPathIsReducedToItsLastSegment() throws Exception {
        UUID shipment = createShipment();
        UUID windows = uploaded(shipment, "C:\\\\Users\\\\clerk\\\\invoice.pdf");
        UUID unix = uploaded(shipment, "../../etc/passwd.pdf");

        assertThat(get(files(shipment) + "/" + windows).expect(200).body().get("fileName").asString())
                .isEqualTo("invoice.pdf");
        assertThat(get(files(shipment) + "/" + unix).expect(200).body().get("fileName").asString())
                .isEqualTo("passwd.pdf");
        // L2: the key is built from the validated name, never from the client path
        String uuid = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";
        String folder = "shipments/gov-files/" + shipment + "/pdf";
        verify(storage).newStorageKey(folder, "invoice.pdf");
        verify(storage).newStorageKey(folder, "passwd.pdf");
        assertThat(keyOf(windows)).matches(folder + "/invoice_" + uuid + "\\.pdf");
        assertThat(keyOf(unix)).matches(folder + "/passwd_" + uuid + "\\.pdf");
        for (String key : List.of(keyOf(windows), keyOf(unix))) {
            assertThat(key.split("/")).hasSize(5).doesNotContain("..", ".");
            assertThat(key).doesNotContain("\\").doesNotContain("Users").doesNotContain("etc");
        }
    }

    @Test
    void renameValidatesTheNameAndIsAuditedWithoutIt() throws Exception {
        UUID shipment = createShipment();
        UUID file = uploaded(shipment, "original.pdf");

        put(files(shipment) + "/" + file, Map.of("fileName", "bad/name.pdf", "fileType", "PDF")).expect(400);
        put(files(shipment) + "/" + file, Map.of("fileName", "  renamed.pdf ", "fileType", "PDF")).expect(200);
        assertThat(jdbc.queryForObject("select file_name from edms.government_files where id = ?", String.class,
                file)).isEqualTo("renamed.pdf");

        JsonNode details = auditDetails("GovernmentFile", file, "UPDATE");
        assertThat(details.get("shipmentId").asString()).isEqualTo(shipment.toString());
        assertThat(details.get("fileNameChanged").asBoolean()).isTrue();
        assertThat(details.get("fileTypeChanged").asBoolean()).isFalse();
        assertThat(details.toString()).doesNotContain("renamed").doesNotContain("original");
    }

    @Test
    void storeFailureLeavesNoRow() throws Exception {
        UUID shipment = createShipment();
        List<String> keys = recordGeneratedKeys();
        doThrow(new RuntimeException("injected store failure")).when(storage)
                .uploadFileToKey(any(MultipartFile.class), anyString());
        Instant before = Instant.now();

        Response r = upload(shipment, "certificate.pdf", "it");

        assertThat(r.status()).isGreaterThanOrEqualTo(500);
        assertThat(rows(shipment)).isZero();
        assertThat(auditActions("GovernmentFile", shipment)).isEmpty();
        // M1: the write may still land, so its intent is due only when the upload lease ends
        String key = keys.get(0);
        assertThat(cleanupsOf(key)).containsExactly("PENDING:-:0:UPLOAD_INTENT");
        assertThat(nextAttemptOf(key)).isAfterOrEqualTo(before.plus(Duration.ofMinutes(5)).minusSeconds(1));
        storageCleanups.retryDue();
        assertThat(cleanupsOf(key)).as("not before the lease ends").containsExactly("PENDING:-:0:UPLOAD_INTENT");

        runDueCleanups();
        assertThat(cleanupsOf(key)).as("deleted, verified later").containsExactly("PENDING:-:1:UPLOAD_INTENT");
        runDueCleanups();
        assertThat(cleanupsOf(key)).containsExactly("COMPLETED:DELETED:2:UPLOAD_INTENT");
    }

    /** F1: the database refuses the row after the object was stored; the rollback cleans the object up durably. */
    @Test
    void databaseFailureAfterTheUploadRemovesTheObject() throws Exception {
        cleanup = new JdbcCleanup(jdbc);
        jdbc.execute("""
                create or replace function edms.it_gf_fail_insert() returns trigger language plpgsql as $$
                begin
                    if new.description = '%s' then raise exception 'injected database failure'; end if;
                    return new;
                end $$""".formatted(FAIL_MARKER));
        jdbc.execute("drop trigger if exists it_gf_fail_insert on edms.government_files");
        jdbc.execute("create trigger it_gf_fail_insert before insert on edms.government_files "
                + "for each row execute function edms.it_gf_fail_insert()");
        UUID shipment = createShipment();
        List<String> keys = recordUploadedKeys();

        Response r = upload(shipment, "certificate.pdf", FAIL_MARKER);

        assertThat(r.status()).isGreaterThanOrEqualTo(500);
        assertThat(rows(shipment)).isZero();
        assertThat(keys).hasSize(1);
        // the write had returned, so the intent was made due at once and handed to the worker
        awaitCleanups();
        assertThat(storage.fileExists(keys.get(0))).as("orphan object").isFalse();
        verify(storage).deleteFile(keys.get(0));
        assertThat(cleanupsOf(keys.get(0))).containsExactly("PENDING:-:1:UPLOAD_INTENT");
        runDueCleanups();
        assertThat(cleanupsOf(keys.get(0))).as("verified gone").containsExactly("COMPLETED:DELETED:2:UPLOAD_INTENT");
    }

    /**
     * Rows the V36 design wrote after an upload whose commit outcome was unknown are still worked off safely: the
     * object may belong to a committed row, so the cleanup checks for a reference first. A referenced object is kept;
     * an unreferenced one is deleted, then verified gone.
     */
    @Test
    void aLegacyAmbiguousUploadIsCleanedUpOnlyIfNoRowReferencesItsObject() throws Exception {
        UUID shipment = createShipment();
        UUID file = uploaded(shipment, "committed.pdf");
        String referenced = keyOf(file);
        String orphan = storage.uploadFile(new MockMultipartFile("file", "orphan.pdf", "application/pdf",
                new ByteArrayInputStream(CONTENT)), "shipments/gov-files/" + shipment + "/pdf").storageKey();
        for (String key : List.of(referenced, orphan)) {
            jdbc.update("insert into edms.government_file_storage_cleanups(storage_key, shipment_id, reason, "
                    + "next_attempt_at) values (?, ?, 'UPLOAD_OUTCOME_UNKNOWN', now() + interval '5 minutes')", key,
                    shipment);
        }

        storageCleanups.retryDue();
        assertThat(cleanupsOf(referenced)).as("not due before the outcome settles").containsExactly(
                "PENDING:-:0:UPLOAD_OUTCOME_UNKNOWN");

        runDueCleanups();
        assertThat(cleanupsOf(referenced)).containsExactly("COMPLETED:STILL_REFERENCED:1:UPLOAD_OUTCOME_UNKNOWN");
        assertThat(storage.fileExists(referenced)).isTrue();
        assertThat(rowExists(file)).isTrue();
        assertThat(storage.fileExists(orphan)).isFalse();
        assertThat(cleanupsOf(orphan)).containsExactly("PENDING:-:1:UPLOAD_OUTCOME_UNKNOWN");
        runDueCleanups();
        assertThat(cleanupsOf(orphan)).containsExactly("COMPLETED:DELETED:2:UPLOAD_OUTCOME_UNKNOWN");
    }

    /** The key the upload asked the store for, recorded before the write. */
    private List<String> recordGeneratedKeys() {
        List<String> keys = new CopyOnWriteArrayList<>();
        doAnswer(invocation -> {
            String key = (String) invocation.callRealMethod();
            keys.add(key);
            return key;
        }).when(storage).newStorageKey(anyString(), anyString());
        return keys;
    }

    /**
     * The store physically writes the object, then its call fails before returning (e.g. the response is lost). The
     * intent was recorded before the write, so the orphan is known; it is due when the upload lease ends (the call
     * failed, so the write may still have been in flight), and a first failed delete is retried until it is gone.
     */
    @Test
    void anObjectWrittenByAnUploadCallThatThenFailsIsCleanedUp() throws Exception {
        UUID shipment = createShipment();
        List<String> keys = recordGeneratedKeys();
        doAnswer(invocation -> {
            invocation.callRealMethod();
            throw new RuntimeException("injected: object written, response lost");
        }).when(storage).uploadFileToKey(any(MultipartFile.class), anyString());
        doThrow(new RuntimeException("injected delete failure")).when(storage).deleteFile(anyString());

        Response r = upload(shipment, "certificate.pdf", "it");

        assertThat(r.status()).isGreaterThanOrEqualTo(500);
        assertThat(rows(shipment)).as("the transaction rolled back").isZero();
        assertThat(keys).hasSize(1);
        String orphan = keys.get(0);
        assertThat(orphan).startsWith("shipments/gov-files/" + shipment + "/pdf/certificate_");
        assertThat(storage.fileExists(orphan)).as("the write landed").isTrue();
        assertThat(cleanupsOf(orphan)).as("durable record of the known key").containsExactly(
                "PENDING:-:0:UPLOAD_INTENT");
        assertThat(cleanupWorker.awaitIdle(Duration.ofSeconds(5))).isTrue();
        verify(storage, never()).deleteFile(anyString());

        runDueCleanups();
        assertThat(cleanupsOf(orphan)).containsExactly("FAILED:-:1:UPLOAD_INTENT");

        doCallRealMethod().when(storage).deleteFile(anyString());
        runDueCleanups();
        assertThat(storage.fileExists(orphan)).as("orphan deleted by the retry").isFalse();
        assertThat(cleanupsOf(orphan)).containsExactly("PENDING:-:2:UPLOAD_INTENT");
        runDueCleanups();
        assertThat(cleanupsOf(orphan)).containsExactly("COMPLETED:DELETED:3:UPLOAD_INTENT");
    }

    /**
     * The cleanup of a failed upload never deletes an object a government file still uses: here the store hands out
     * the key of another shipment's existing file and the write fails without touching it.
     */
    @Test
    void aFailedUploadsCleanupNeverDeletesAnObjectAnotherFileReferences() throws Exception {
        UUID other = createShipment();
        UUID existing = uploaded(other, "existing.pdf");
        String referenced = keyOf(existing);
        UUID shipment = createShipment();
        doAnswer(invocation -> referenced).when(storage).newStorageKey(anyString(), anyString());
        doThrow(new RuntimeException("injected store failure")).when(storage)
                .uploadFileToKey(any(MultipartFile.class), anyString());

        assertThat(upload(shipment, "certificate.pdf", "it").status()).isGreaterThanOrEqualTo(500);
        runDueCleanups();

        assertThat(cleanupsOf(referenced)).containsExactly("COMPLETED:STILL_REFERENCED:1:UPLOAD_INTENT");
        assertThat(storage.fileExists(referenced)).isTrue();
        assertThat(rowExists(existing)).isTrue();
        verify(storage, never()).deleteFile(referenced);
        assertThat(getBytes(files(other) + "/" + existing + "/download").body()).isEqualTo(CONTENT);
    }

    // ------------------------------------------------------------------ GF-04: soft delete and standalone purge

    @Test
    void softDeleteKeepsTheObjectAndHidesTheFile() throws Exception {
        UUID shipment = createShipment();
        UUID file = uploaded(shipment, "certificate.pdf");
        String key = keyOf(file);

        delete(files(shipment) + "/" + file).expect(204);

        assertThat(active(file)).isFalse();
        assertThat(storage.fileExists(key)).as("object retained").isTrue();
        verify(storage, never()).deleteFile(anyString());
        assertThat(getBytes(files(shipment) + "/" + file + "/download").statusCode()).isEqualTo(404);
        assertThat(get(files(shipment)).expect(200).body().get("content")).isEmpty();
        assertThat(get(files(shipment) + "/deleted").expect(200).body().get("content").get(0).get("id").asString())
                .isEqualTo(file.toString());
        assertThat(auditDetails("GovernmentFile", file, "DELETE").get("storageObject").asString())
                .isEqualTo("RETAINED");
    }

    /** No retention period (owner decision 2026-10-31): a file soft-deleted a moment ago is purged at once. */
    @Test
    void aSoftDeletedFileIsPurgedAtOnceRowFirstThenObject() throws Exception {
        UUID shipment = createShipment();
        UUID file = uploaded(shipment, "certificate.pdf");
        String key = keyOf(file);
        delete(files(shipment) + "/" + file).expect(204);

        delete(files(shipment) + "/" + file + "/purge").expect(204);
        awaitCleanups();

        assertThat(rowExists(file)).isFalse();
        assertThat(storage.fileExists(key)).isFalse();
        assertThat(cleanupsOf(key)).containsExactly("COMPLETED:DELETED:1:GOVERNMENT_FILE_PURGE");
        assertThat(auditActions("GovernmentFile", file)).containsExactly("UPLOAD", "DELETE", "PURGE");
        JsonNode purge = auditDetails("GovernmentFile", file, "PURGE");
        assertThat(purge.get("purgeScope").asString()).isEqualTo("GOVERNMENT_FILE");
        assertThat(purge.get("databasePurge").asString()).isEqualTo("COMMITTED_WITH_THIS_RECORD");
        assertThat(purge.get("storageCleanup").asString()).isEqualTo("PENDING");
        String cleanupId = purge.get("storageCleanupId").asString();
        JsonNode done = auditDetails("GovernmentFileStorageCleanup", cleanupId, "STORAGE_CLEANUP_COMPLETED");
        assertThat(done.get("governmentFileId").asString()).isEqualTo(file.toString());
        assertThat(done.get("outcome").asString()).isEqualTo("DELETED");
        assertThat(done.toString()).doesNotContain(key);
    }

    @Test
    void anActiveFileCannotBePurged() throws Exception {
        UUID shipment = createShipment();
        UUID file = uploaded(shipment, "certificate.pdf");

        delete(files(shipment) + "/" + file + "/purge").expect(404);
        assertThat(active(file)).isTrue();
        verify(storage, never()).deleteFile(anyString());
    }

    @Test
    void purgeNeedsThePurgePermission() throws Exception {
        UUID shipment = createShipment();
        UUID file = uploaded(shipment, "certificate.pdf");
        delete(files(shipment) + "/" + file).expect(204);

        Response r = send("DELETE", files(shipment) + "/" + file + "/purge", userWithoutPermissions(), null);

        assertThat(r.status()).isEqualTo(403);
        assertThat(rowExists(file)).isTrue();
        assertThat(storage.fileExists(keyOf(file))).isTrue();
        assertThat(auditActions("GovernmentFile", file)).doesNotContain("PURGE");
    }

    /**
     * The object delete after the commit fails: the purge stands, the object is kept and its cleanup stays open
     * (never a row without its object). The retry job then deletes it; repeating the cleanup changes nothing.
     */
    @Test
    void anObjectDeleteFailureAfterPurgeIsRetriedUntilItSucceeds() throws Exception {
        UUID shipment = createShipment();
        UUID file = uploaded(shipment, "certificate.pdf");
        String key = keyOf(file);
        delete(files(shipment) + "/" + file).expect(204);
        doThrow(new RuntimeException("injected delete failure")).when(storage).deleteFile(eq(key));

        delete(files(shipment) + "/" + file + "/purge").expect(204);
        awaitCleanups();

        assertThat(rowExists(file)).isFalse();
        assertThat(storage.fileExists(key)).isTrue();
        assertThat(cleanupsOf(key)).containsExactly("FAILED:-:1:GOVERNMENT_FILE_PURGE");
        assertThat(jdbc.queryForObject("select last_error from edms.government_file_storage_cleanups "
                + "where storage_key = ?", String.class, key)).contains("injected delete failure");

        storageCleanups.retryDue();
        assertThat(cleanupsOf(key)).as("not retried before its backoff").containsExactly(
                "FAILED:-:1:GOVERNMENT_FILE_PURGE");
        // a second worker that read this id before the failure set the backoff cannot claim it under the lock now
        UUID failedCleanup = UUID.fromString(
                auditDetails("GovernmentFile", file, "PURGE").get("storageCleanupId").asString());
        assertThat(storageCleanups.attempt(failedCleanup)).as("stale claim").isFalse();
        assertThat(cleanupsOf(key)).containsExactly("FAILED:-:1:GOVERNMENT_FILE_PURGE");
        verify(storage, times(1)).deleteFile(key);

        doCallRealMethod().when(storage).deleteFile(eq(key));
        makeCleanupsDue();
        storageCleanups.retryDue();

        assertThat(storage.fileExists(key)).isFalse();
        assertThat(cleanupsOf(key)).containsExactly("COMPLETED:DELETED:2:GOVERNMENT_FILE_PURGE");
        String cleanupId = auditDetails("GovernmentFile", file, "PURGE").get("storageCleanupId").asString();
        assertThat(auditActions("GovernmentFileStorageCleanup", cleanupId)).containsExactly(
                "STORAGE_CLEANUP_FAILED", "STORAGE_CLEANUP_COMPLETED");

        assertThat(storageCleanups.attempt(UUID.fromString(cleanupId))).as("idempotent").isTrue();
        assertThat(cleanupsOf(key)).containsExactly("COMPLETED:DELETED:2:GOVERNMENT_FILE_PURGE");
    }

    // ------------------------------------------------------------------ Shipment soft delete and permanent purge

    /** Supersedes GF-02: a Shipment purge removes all its files, active and soft-deleted, then their objects. */
    @Test
    void shipmentPurgeRemovesActiveAndSoftDeletedFilesAndTheirObjects() throws Exception {
        UUID shipment = createShipment();
        UUID kept = uploaded(shipment, "kept.pdf");
        UUID removed = uploaded(shipment, "removed.pdf");
        String keptKey = keyOf(kept);
        String removedKey = keyOf(removed);
        delete(files(shipment) + "/" + removed).expect(204);

        delete("/shipments/" + shipment).expect(204);
        assertThat(auditActions("Shipment", shipment)).contains("DELETE");
        assertThat(rows(shipment)).as("a soft delete keeps the files").isEqualTo(2);
        assertThat(storage.fileExists(keptKey)).isTrue();

        delete("/shipments/" + shipment + "/purge").expect(204);
        awaitCleanups();

        assertThat(shipmentExists(shipment)).isFalse();
        assertThat(rows(shipment)).isZero();
        assertThat(storage.fileExists(keptKey)).isFalse();
        assertThat(storage.fileExists(removedKey)).isFalse();
        assertThat(cleanupsOf(keptKey)).containsExactly("COMPLETED:DELETED:1:SHIPMENT_PURGE");
        assertThat(cleanupsOf(removedKey)).containsExactly("COMPLETED:DELETED:1:SHIPMENT_PURGE");

        assertThat(auditActions("Shipment", shipment)).contains("DELETE", "GOVERNMENT_FILES_PURGED", "PURGE");
        JsonNode summary = auditDetails("Shipment", shipment, "GOVERNMENT_FILES_PURGED");
        assertThat(summary.get("fileCount").asInt()).isEqualTo(2);
        List<String> purgedIds = new java.util.ArrayList<>();
        summary.get("governmentFileIds").forEach(id -> purgedIds.add(id.asString()));
        assertThat(purgedIds).containsExactlyInAnyOrder(kept.toString(), removed.toString());
        assertThat(summary.get("storageCleanupIds")).hasSize(2);
        assertThat(summary.get("databasePurge").asString()).isEqualTo("COMMITTED_WITH_THIS_RECORD");
        assertThat(summary.toString()).doesNotContain("kept.pdf").doesNotContain("removed.pdf");
        for (UUID file : List.of(kept, removed)) {
            JsonNode purge = auditDetails("GovernmentFile", file, "PURGE");
            assertThat(purge.get("purgeScope").asString()).isEqualTo("SHIPMENT");
            assertThat(purge.get("shipmentId").asString()).isEqualTo(shipment.toString());
        }
    }

    @Test
    void anActiveShipmentIsNotPurgedAndKeepsItsFiles() throws Exception {
        UUID shipment = createShipment();
        UUID file = uploaded(shipment, "kept.pdf");

        assertThat(delete("/shipments/" + shipment + "/purge").status()).isEqualTo(409);

        assertThat(rowExists(file)).isTrue();
        assertThat(storage.fileExists(keyOf(file))).isTrue();
        assertThat(cleanupsOfShipment(shipment)).isZero();
    }

    /**
     * The shipment's own delete fails after its files were removed in the same transaction: everything rolls back,
     * the rows and objects stay, and no cleanup or purge audit is left behind.
     */
    @Test
    void aFailedShipmentPurgeRollsBackTheFileRemoval() throws Exception {
        cleanup = new JdbcCleanup(jdbc);
        jdbc.execute("""
                create or replace function edms.it_gf_fail_shipment_delete() returns trigger language plpgsql as $$
                begin
                    if old.vessel = '%s' then raise exception 'injected shipment delete failure'; end if;
                    return old;
                end $$""".formatted(FAIL_PURGE_VESSEL));
        jdbc.execute("drop trigger if exists it_gf_fail_shipment_delete on edms.shipments");
        jdbc.execute("create trigger it_gf_fail_shipment_delete before delete on edms.shipments "
                + "for each row execute function edms.it_gf_fail_shipment_delete()");
        UUID shipment = createShipment(FAIL_PURGE_VESSEL);
        UUID active = uploaded(shipment, "a.pdf");
        UUID deleted = uploaded(shipment, "b.pdf");
        delete(files(shipment) + "/" + deleted).expect(204);
        delete("/shipments/" + shipment).expect(204);

        Response r = delete("/shipments/" + shipment + "/purge");

        assertThat(r.status()).isGreaterThanOrEqualTo(400);
        assertThat(shipmentExists(shipment)).isTrue();
        assertThat(rows(shipment)).isEqualTo(2);
        assertThat(storage.fileExists(keyOf(active))).isTrue();
        assertThat(storage.fileExists(keyOf(deleted))).isTrue();
        verify(storage, never()).deleteFile(anyString());
        assertThat(cleanupsOfShipment(shipment)).isZero();
        assertThat(auditActions("Shipment", shipment)).doesNotContain("GOVERNMENT_FILES_PURGED", "PURGE");
        assertThat(auditActions("GovernmentFile", active)).doesNotContain("PURGE");
    }

    /**
     * Purge wins the race: the shipment row is locked and deleted while an upload is in flight. The upload waits for
     * the lock after storing its object, then finds no shipment, and its rollback removes the object.
     */
    @Test
    void uploadRacingAShipmentDeletionWaitsAndLeavesNoOrphan() throws Exception {
        UUID shipment = createShipment();
        List<String> keys = recordUploadedKeys();
        CompletableFuture<Response> upload;
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            try (var s = c.prepareStatement("select id from edms.shipments where id = ? for update")) {
                s.setObject(1, shipment);
                s.executeQuery();
            }
            upload = CompletableFuture.supplyAsync(() -> {
                try {
                    return upload(shipment, "late.pdf", "it");
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            });
            Thread.sleep(1500);
            assertThat(upload).as("upload waits for the shipment lock").isNotDone();
            assertThat(keys).as("the object was stored before the lock").hasSize(1);
            try (var s = c.prepareStatement("delete from edms.shipments where id = ?")) {
                s.setObject(1, shipment);
                assertThat(s.executeUpdate()).isEqualTo(1);
            }
            c.commit();
        }
        Response r = upload.get(30, TimeUnit.SECONDS);

        assertThat(r.status()).isEqualTo(404);
        assertThat(rows(shipment)).isZero();
        awaitCleanups();
        assertThat(storage.fileExists(keys.get(0))).as("orphan object").isFalse();
        assertThat(cleanupsOf(keys.get(0))).containsExactly("PENDING:-:1:UPLOAD_INTENT");
        runDueCleanups();
        assertThat(cleanupsOf(keys.get(0))).containsExactly("COMPLETED:DELETED:2:UPLOAD_INTENT");
    }

    /**
     * An upload that passed its shipment check and stored its object is still in flight while the shipment is
     * soft-deleted and permanently purged through the API. The purge removes the files it sees; the late upload then
     * finds no shipment under its lock, attaches nothing, and its object is cleaned up.
     */
    @Test
    void anUploadInFlightDuringAShipmentPurgeLeavesNoFileAndNoOrphan() throws Exception {
        UUID shipment = createShipment();
        UUID existing = uploaded(shipment, "existing.pdf");
        String existingKey = keyOf(existing);
        List<String> keys = new CopyOnWriteArrayList<>();
        java.util.concurrent.CountDownLatch stored = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        doAnswer(invocation -> {
            FileUploadResponse response = (FileUploadResponse) invocation.callRealMethod();
            keys.add(response.storageKey());
            stored.countDown();
            assertThat(release.await(30, TimeUnit.SECONDS)).isTrue();
            return response;
        }).when(storage).uploadFileToKey(any(MultipartFile.class), anyString());

        CompletableFuture<Response> upload = CompletableFuture.supplyAsync(() -> {
            try {
                return upload(shipment, "late.pdf", "it");
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        assertThat(stored.await(30, TimeUnit.SECONDS)).as("the upload stored its object").isTrue();
        delete("/shipments/" + shipment).expect(204);
        delete("/shipments/" + shipment + "/purge").expect(204);
        release.countDown();

        assertThat(upload.get(30, TimeUnit.SECONDS).status()).isEqualTo(404);
        awaitCleanups();
        assertThat(shipmentExists(shipment)).isFalse();
        assertThat(rows(shipment)).isZero();
        assertThat(storage.fileExists(existingKey)).isFalse();
        assertThat(cleanupsOf(existingKey)).containsExactly("COMPLETED:DELETED:1:SHIPMENT_PURGE");
        assertThat(storage.fileExists(keys.get(0))).as("orphan object").isFalse();
        runDueCleanups();
        assertThat(cleanupsOf(keys.get(0))).containsExactly("COMPLETED:DELETED:2:UPLOAD_INTENT");
    }

    // ------------------------------------------------------------------ M1/L6: upload intent, crashes, late writes

    /** A process that crashed after recording its intent, before writing: nothing to delete, the intent completes. */
    @Test
    void anIntentWhoseUploadNeverStartedCompletes() throws Exception {
        UUID shipment = createShipment();
        String key = "shipments/gov-files/" + shipment + "/pdf/never-written_" + UUID.randomUUID() + ".pdf";
        storageCleanups.recordUploadIntent(key, shipment);

        storageCleanups.retryDue();
        assertThat(cleanupsOf(key)).as("the upload may still be running").containsExactly("PENDING:-:0:UPLOAD_INTENT");
        runDueCleanups();
        runDueCleanups();
        assertThat(cleanupsOf(key)).containsExactly("COMPLETED:DELETED:2:UPLOAD_INTENT");
    }

    /** A process that crashed after its write, before its commit: the intent leads to the orphan after the lease. */
    @Test
    void anObjectWrittenBeforeACrashIsCleanedUpAfterTheLease() throws Exception {
        UUID shipment = createShipment();
        String key = storage.newStorageKey("shipments/gov-files/" + shipment + "/pdf", "crash.pdf");
        UploadIntent intent = storageCleanups.recordUploadIntent(key, shipment);
        storage.uploadFileToKey(new MockMultipartFile("file", "crash.pdf", "application/pdf", CONTENT), key);
        // the process dies here: no commit, no abandon callback

        assertThat(intent.writeDeadline()).isAfter(Instant.now());
        assertThat(storage.fileExists(key)).isTrue();
        runDueCleanups();
        assertThat(storage.fileExists(key)).isFalse();
        runDueCleanups();
        assertThat(cleanupsOf(key)).containsExactly("COMPLETED:DELETED:2:UPLOAD_INTENT");
    }

    /**
     * L6 and the commit fence: the cleanup takes over an intent while its upload's write is still in flight (here
     * past the lease, e.g. a stalled client) and deletes first; the write then lands late. The upload's commit is
     * refused under the intent's row lock, so no file row ever references the deleted key; the verification finds the
     * late object and deletes it again; only a check that finds it gone completes the cleanup. Another file of the
     * same shipment is never touched.
     */
    @Test
    void aLateWriteAfterTheFirstDeleteIsFencedOffAndRemovedByVerification() throws Exception {
        UUID shipment = createShipment();
        UUID kept = uploaded(shipment, "kept.pdf");
        String keptKey = keyOf(kept);
        List<String> keys = recordGeneratedKeys();
        CountDownLatch writing = new CountDownLatch(1);
        CountDownLatch land = new CountDownLatch(1);
        doAnswer(invocation -> {
            writing.countDown();
            assertThat(land.await(30, TimeUnit.SECONDS)).isTrue();
            return invocation.callRealMethod();
        }).when(storage).uploadFileToKey(any(MultipartFile.class), anyString());

        CompletableFuture<Response> upload = CompletableFuture.supplyAsync(() -> {
            try {
                return upload(shipment, "late.pdf", "it");
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        assertThat(writing.await(30, TimeUnit.SECONDS)).isTrue();
        String key = keys.get(0);

        runDueCleanups();
        assertThat(cleanupsOf(key)).as("first delete, before the write landed").containsExactly(
                "PENDING:-:1:UPLOAD_INTENT");
        assertThat(storage.fileExists(key)).isFalse();

        land.countDown();
        Response r = upload.get(30, TimeUnit.SECONDS);
        assertThat(r.status()).as("the upload is fenced off").isEqualTo(409);
        assertThat(rows(shipment)).as("only the kept file").isEqualTo(1);
        assertThat(storage.fileExists(key)).as("the late write landed").isTrue();

        runDueCleanups();
        assertThat(storage.fileExists(key)).as("deleted again by the verification").isFalse();
        assertThat(cleanupsOf(key)).containsExactly("PENDING:-:2:UPLOAD_INTENT");
        assertThat(jdbc.queryForObject("select late_objects from edms.government_file_storage_cleanups "
                + "where storage_key = ?", Integer.class, key)).isEqualTo(1);
        runDueCleanups();
        assertThat(cleanupsOf(key)).containsExactly("COMPLETED:DELETED:3:UPLOAD_INTENT");

        assertThat(storage.fileExists(keptKey)).isTrue();
        assertThat(getBytes(files(shipment) + "/" + kept + "/download").body()).isEqualTo(CONTENT);
        verify(storage, never()).deleteFile(keptKey);
    }

    // ------------------------------------------------------------------ GF-03: concurrent rename/delete/purge

    /** A call as the logged-in admin on another thread: PUT with a body, or DELETE without one. */
    private CompletableFuture<Integer> async(String method, String path, Object body) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return ("PUT".equals(method) ? put(path, body) : delete(path)).status();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
    }

    /** Holds the file row lock, starts the calls, checks they all wait, then releases them. */
    private List<Integer> raceOnLockedFile(UUID file, List<java.util.function.Supplier<CompletableFuture<Integer>>> calls)
            throws Exception {
        List<CompletableFuture<Integer>> started = new java.util.ArrayList<>();
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            try (var s = c.prepareStatement("select id from edms.government_files where id = ? for update")) {
                s.setObject(1, file);
                s.executeQuery();
            }
            calls.forEach(call -> started.add(call.get()));
            Thread.sleep(1500);
            for (CompletableFuture<Integer> call : started) {
                assertThat(call).as("each call waits for the file row lock").isNotDone();
            }
            c.commit();
        }
        List<Integer> statuses = new java.util.ArrayList<>();
        for (CompletableFuture<Integer> call : started) {
            statuses.add(call.get(30, TimeUnit.SECONDS));
        }
        return statuses;
    }

    @Test
    void concurrentRenameAndDeleteRunOneAfterTheOther() throws Exception {
        for (int round = 0; round < 3; round++) {
            UUID shipment = createShipment();
            UUID file = uploaded(shipment, "race.pdf");
            String path = files(shipment) + "/" + file;

            List<Integer> statuses = raceOnLockedFile(file, List.of(
                    () -> async("PUT", path, Map.of("fileName", "renamed.pdf", "fileType", "PDF")),
                    () -> async("DELETE", path, null)));

            int rename = statuses.get(0);
            int delete = statuses.get(1);
            assertThat(delete).isEqualTo(204);
            assertThat(rename).as("rename after the delete finds no active file").isIn(200, 404);
            assertThat(active(file)).isFalse();
            String name = jdbc.queryForObject("select file_name from edms.government_files where id = ?",
                    String.class, file);
            assertThat(name).isEqualTo(rename == 200 ? "renamed.pdf" : "race.pdf");
            assertThat(storage.fileExists(keyOf(file))).isTrue();
        }
    }

    @Test
    void concurrentDeletesAndPurgesDoNotFail() throws Exception {
        UUID shipment = createShipment();
        UUID file = uploaded(shipment, "twice.pdf");
        String path = files(shipment) + "/" + file;

        List<Integer> deletes = raceOnLockedFile(file, List.of(() -> async("DELETE", path, null),
                () -> async("DELETE", path, null)));
        assertThat(Set.copyOf(deletes)).containsExactlyInAnyOrder(204, 404);

        String key = keyOf(file);
        List<Integer> purges = raceOnLockedFile(file, List.of(() -> async("DELETE", path + "/purge", null),
                () -> async("DELETE", path + "/purge", null)));
        assertThat(Set.copyOf(purges)).containsExactlyInAnyOrder(204, 404);
        awaitCleanups();
        assertThat(rowExists(file)).isFalse();
        assertThat(storage.fileExists(key)).isFalse();
        assertThat(cleanupsOf(key)).as("one cleanup, from the purge that won").hasSize(1);
    }

    /**
     * A Shipment purge, a standalone purge and a rename of the same file all wait for its row lock; whatever the
     * order, nothing fails, the file is gone once, and its object is cleaned up exactly once.
     */
    @Test
    void shipmentPurgeRacingAFilePurgeAndARename() throws Exception {
        UUID shipment = createShipment();
        UUID file = uploaded(shipment, "contested.pdf");
        String key = keyOf(file);
        String path = files(shipment) + "/" + file;
        delete(path).expect(204);
        delete("/shipments/" + shipment).expect(204);

        List<Integer> statuses = raceOnLockedFile(file, List.of(
                () -> async("DELETE", "/shipments/" + shipment + "/purge", null),
                () -> async("DELETE", path + "/purge", null),
                () -> async("PUT", path, Map.of("fileName", "renamed.pdf", "fileType", "PDF"))));

        assertThat(statuses.get(0)).as("shipment purge").isEqualTo(204);
        assertThat(statuses.get(1)).as("file purge").isIn(204, 404);
        assertThat(statuses.get(2)).as("rename of a file of a deleted shipment").isEqualTo(404);
        awaitCleanups();
        assertThat(shipmentExists(shipment)).isFalse();
        assertThat(rowExists(file)).isFalse();
        assertThat(storage.fileExists(key)).isFalse();
        assertThat(cleanupsOf(key)).hasSize(1).allMatch(row -> row.startsWith("COMPLETED:DELETED:1:"));
        assertThat(auditActions("GovernmentFile", file).stream().filter("PURGE"::equals)).hasSize(1);
    }
}
