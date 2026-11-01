package com.almanara.edms.file.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.unit.DataSize;
import org.springframework.web.multipart.MultipartFile;

import com.almanara.edms.file.config.R2StorageProperties;

import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectResponse;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/**
 * Government File uploads now write under a key generated before the write ({@code newStorageKey} +
 * {@code uploadFileToKey}). That path keeps every check of {@code uploadFile(MultipartFile, prefix)}: nothing is
 * written for an empty file, an oversized file, a type outside the allow-list or a blank key, and the key has exactly
 * the format and sanitization the store has always produced. No R2 call is made (S3 client mocked).
 */
class R2UploadToKeyValidationTest {

    private static final String PDF = "application/pdf";
    /** Content with a real PDF header (uploads are checked by magic bytes), within the 16-byte test limit. */
    private static final String PDF_BYTES = "%PDF-1.4";

    private final S3Client client = mock(S3Client.class);
    private final R2FileStorageService storage = r2(client);

    private static R2FileStorageService r2(S3Client client) {
        R2StorageProperties properties = new R2StorageProperties();
        properties.setBucketName("bucket");
        properties.setEndpoint("https://r2.invalid");
        R2FileStorageService storage = new R2FileStorageService(client, mock(S3Presigner.class), properties);
        ReflectionTestUtils.setField(storage, "maxFileSize", DataSize.ofBytes(16));
        return storage;
    }

    private static MultipartFile file(String name, String contentType, String content) {
        return new MockMultipartFile("file", name, contentType, content.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void everyUploadCheckStillRunsBeforeAnythingIsWritten() {
        String key = storage.newStorageKey("shipments/gov-files/s/pdf", "a.pdf");
        assertThatThrownBy(() -> storage.uploadFileToKey(file("a.pdf", PDF, ""), key))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("empty");
        assertThatThrownBy(() -> storage.uploadFileToKey(file("a.pdf", PDF, "x".repeat(17)), key))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("exceeds maximum");
        assertThatThrownBy(() -> storage.uploadFileToKey(file("a.html", "text/html", "<p>"), key))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("File type not allowed");
        assertThatThrownBy(() -> storage.uploadFileToKey(file("a.pdf", PDF, PDF_BYTES), " "))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Storage key");
        // the same refusals as the prefix-based upload
        assertThatThrownBy(() -> storage.uploadFile(file("a.html", "text/html", "<p>"), "p"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("File type not allowed");
        verify(client, never()).putObject(any(PutObjectRequest.class), any(RequestBody.class));
    }

    @Test
    void aValidFileIsWrittenUnderExactlyTheGivenKey() {
        when(client.putObject(any(PutObjectRequest.class), any(RequestBody.class)))
                .thenReturn(PutObjectResponse.builder().eTag("e").build());
        String key = storage.newStorageKey("shipments/gov-files/s/pdf", "certificate.pdf");

        assertThat(storage.uploadFileToKey(file("certificate.pdf", PDF, PDF_BYTES), key).storageKey()).isEqualTo(key);

        ArgumentCaptor<PutObjectRequest> request = ArgumentCaptor.forClass(PutObjectRequest.class);
        verify(client).putObject(request.capture(), any(RequestBody.class));
        assertThat(request.getValue().key()).isEqualTo(key);
        assertThat(request.getValue().bucket()).isEqualTo("bucket");
        assertThat(request.getValue().contentType()).isEqualTo(PDF);
    }

    /** The pre-generated key has the store's own format: prefix, sanitized base name, a random UUID, extension. */
    @Test
    void theKeyHasTheStoresFormatAndSanitization() {
        String uuid = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";
        assertThat(storage.newStorageKey("/shipments/gov-files/s/pdf/", "certificate.pdf"))
                .matches("shipments/gov-files/s/pdf/certificate_" + uuid + "\\.pdf");
        assertThat(storage.newStorageKey("p", "../../etc/passwd.pdf")).matches("p/[^/]*etc_passwd_" + uuid + "\\.pdf")
                .doesNotContain("..");
        assertThat(storage.newStorageKey("p", "noextension")).matches("p/file_" + uuid);
        assertThat(storage.newStorageKey("p", "a.pdf")).isNotEqualTo(storage.newStorageKey("p", "a.pdf"));
    }

    /**
     * L2: Government Files pass the validated base name, so the key never carries a client path; the format is the
     * same as for every existing object (no existing key changes). Spaces, Unicode, several dots and a leading dot
     * keep their established handling.
     */
    @Test
    void keysFromValidatedNamesKeepTheEstablishedFormat() {
        String uuid = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";
        String p = "shipments/gov-files/s/pdf";
        assertThat(storage.newStorageKey(p, "invoice.pdf")).matches(p + "/invoice_" + uuid + "\\.pdf");
        assertThat(storage.newStorageKey(p, "Invoice 2026 (final).pdf"))
                .matches(p + "/Invoice 2026 \\(final\\)_" + uuid + "\\.pdf");
        assertThat(storage.newStorageKey(p, "شهادة المنشأ.pdf")).matches(p + "/شهادة المنشأ_" + uuid + "\\.pdf");
        assertThat(storage.newStorageKey(p, "a.b.c.tar.pdf")).matches(p + "/a\\.b\\.c\\.tar_" + uuid + "\\.pdf");
        assertThat(storage.newStorageKey(p, "..pdf")).matches(p + "/\\._" + uuid + "\\.pdf");
        for (String name : new String[] { "invoice.pdf", "a.b.c.tar.pdf", "..pdf", "شهادة.pdf" }) {
            String key = storage.newStorageKey(p, name);
            assertThat(key.substring(p.length() + 1)).as(name).doesNotContain("/").doesNotContain("\\");
            assertThat(key.split("/")).as(name).doesNotContain("..", ".");
        }
    }

    /** L1: the stand-alone check refuses exactly what the write would refuse, without touching the store. */
    @Test
    void validateUploadRefusesWhatTheWriteRefuses() {
        assertThatThrownBy(() -> storage.validateUpload(file("a.pdf", PDF, ""))).hasMessageContaining("empty");
        assertThatThrownBy(() -> storage.validateUpload(file("a.pdf", PDF, "x".repeat(17))))
                .hasMessageContaining("exceeds maximum");
        assertThatThrownBy(() -> storage.validateUpload(file("a.html", "text/html", "<p>")))
                .hasMessageContaining("File type not allowed");
        assertThatThrownBy(() -> storage.validateUpload(file(" ", PDF, "ok"))).hasMessageContaining("File name");
        storage.validateUpload(file("a.pdf", PDF, PDF_BYTES));
        storage.validateUpload(file("a.pdf", null, PDF_BYTES));
        verify(client, never()).putObject(any(PutObjectRequest.class), any(RequestBody.class));
    }

    /** The longest call is the client's whole-call timeout, retries included (R2Config). */
    @Test
    void theLongestCallIsTheConfiguredApiCallTimeout() {
        assertThat(storage.maxCallDuration()).isEqualTo(java.time.Duration.ofSeconds(120));
    }
}
