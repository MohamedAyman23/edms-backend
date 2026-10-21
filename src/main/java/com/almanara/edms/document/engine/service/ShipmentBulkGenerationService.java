package com.almanara.edms.document.engine.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.exception.BadRequestException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.document.engine.dto.SelectionRequest;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.engine.exception.DocumentGenerationException;
import com.almanara.edms.document.engine.exception.MissingSelectedRowsException;
import com.almanara.edms.document.engine.ledger.BulkTransactionRunner;
import com.almanara.edms.document.engine.ledger.BulkTransactionRunner.Classification;
import com.almanara.edms.document.engine.ledger.BulkTransactionRunner.RunOutcome;
import com.almanara.edms.document.engine.service.ShipmentBulkItemExecutor.CreateCommand;
import com.almanara.edms.document.engine.service.ShipmentBulkItemExecutor.RetryCommand;
import com.almanara.edms.document.generated.GeneratedDocumentRepository;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.generated.entity.GeneratedDocument.DocumentStatus;
import com.almanara.edms.document.selection.DocumentDataAccess;
import com.almanara.edms.document.selection.DocumentSelectionService;
import com.almanara.edms.document.selection.RuntimeValuesPrecedence;
import com.almanara.edms.document.signature.service.SignatureService;
import com.almanara.edms.document.template.entity.Template;
import com.almanara.edms.document.type.DocumentTypeReadiness;
import com.almanara.edms.document.type.DocumentTypeReadiness.Readiness;
import com.almanara.edms.document.type.DocumentTypeRepository;
import com.almanara.edms.document.type.entity.DocumentType;
import com.almanara.edms.shipment.dto.BulkItemOutcome;
import com.almanara.edms.shipment.dto.BulkOrigin;
import com.almanara.edms.shipment.dto.EffectiveSelection;
import com.almanara.edms.shipment.dto.ShipmentBulkGenerationRequest;
import com.almanara.edms.shipment.dto.ShipmentBulkGenerationResponse;
import com.almanara.edms.shipment.dto.ShipmentBulkItemRequest;
import com.almanara.edms.shipment.dto.ShipmentBulkItemResult;
import com.almanara.edms.shipment.dto.ShipmentBulkRetryFailedRequest;
import com.almanara.edms.shipment.entity.Shipment;
import com.almanara.edms.shipment.repository.ShipmentRepository;
import com.almanara.edms.shipment.service.ShipmentDocumentSelectionService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Bulk document generation for one shipment (spec 011). Deliberately <b>not</b> transactional: it chooses the items,
 * decides per item what is to happen (report, retry or create), rejects what cannot be created before any document
 * number is taken, and runs each accepted item as <b>one transaction of its own</b> through
 * {@link BulkTransactionRunner}, whose body is {@link ShipmentBulkItemExecutor#decideCreate} or
 * {@link ShipmentBulkItemExecutor#decideRetry}. A body that asks for it ({@link ItemDecision#mustRollBack}) is rolled
 * back, so a number taken for a duplicate is never consumed. Items are independent and results keep the request order.
 * <p>
 * The runner's classification decides what may be reported: {@code COMMITTED} and {@code CONFIRMED_ROLLBACK} are
 * settled and mapped from the decision or from the typed failure ({@link BulkFailureClassifier}); {@code UNCERTAIN}
 * (the commit's result is unknown) is settled only by re-reading the persisted state of the shipment's documents
 * (DEC-03): a blocking document is reported as it is, never as {@code QUEUED}; otherwise the item is
 * {@code FAILED_TO_QUEUE} with {@code COMMIT_OUTCOME_UNCERTAIN} and {@code retryable=true} (DEC-14). No rollback is
 * ever inferred from a missing document. No request identity or ledger exists in v1 (DEC-01): a resubmission is safe
 * because of the duplicate rule, and the reconciliation GET shows the current state.
 * <p>
 * The request-level authorization (generate authority, shipment read, the strict table check) belongs to the caller
 * (the controller); this service uses the current user only as the requester of the generation. The runner must not
 * be entered inside a transaction, so this service and its callers stay non-transactional.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ShipmentBulkGenerationService {

    static final int MAX_ITEMS = 50;

    static final String REASON_TYPE_NOT_FOUND = "TYPE_NOT_FOUND";
    static final String REASON_FORMAT_REQUIRED = "FORMAT_REQUIRED";
    static final String REASON_SIGNATURE_NOT_OWNED = "SIGNATURE_NOT_OWNED";
    static final String REASON_DATA_NOT_READABLE = "DATA_NOT_READABLE";
    static final String REASON_SELECTION_NOT_AUTHORIZED = "SELECTION_NOT_AUTHORIZED";
    static final String REASON_SELECTION_INVALID = "SELECTION_INVALID";
    static final String REASON_SELECTION_ROWS_MISSING = "SELECTION_ROWS_MISSING";
    static final String REASON_TRANSIENT_CONFLICT = "TRANSIENT_DATABASE_CONFLICT";
    static final String REASON_UNEXPECTED_ERROR = "UNEXPECTED_ERROR";
    static final String REASON_COMMIT_OUTCOME_UNCERTAIN = "COMMIT_OUTCOME_UNCERTAIN";

    private final ShipmentRepository shipments;
    private final ShipmentDocumentSelectionService shipmentSelections;
    private final DocumentTypeRepository types;
    private final DocumentTypeReadiness readiness;
    private final GeneratedDocumentRepository documents;
    private final DocumentDataResolver dataResolver;
    private final DocumentSelectionService selectionRules;
    private final SignatureService signatures;
    private final ShipmentBulkItemExecutor executor;
    private final BulkTransactionRunner runner;
    private final DocumentDataAccess dataAccess;
    private final AuditLogService auditLogService;

    /**
     * What one request resolved once. {@code retryAll}: each item retries one named document, so a blocked or uncertain
     * one is reported as itself (D-D, Q-UC).
     */
    private record Batch(UUID shipmentId, String userId, List<TableData> shipmentTables,
            Map<String, String> customValues, Map<UUID, DocumentType> typesById, Map<UUID, Readiness> readinessById,
            boolean retryAll) {
    }

    /**
     * @param request null or without {@code items}: the shipment's saved selection, else the defaults
     * @throws BadRequestException       when there is nothing to generate or more than {@value #MAX_ITEMS} items
     * @throws ResourceNotFoundException when the shipment is unknown or inactive
     */
    public ShipmentBulkGenerationResponse generate(UUID shipmentId, ShipmentBulkGenerationRequest request) {
        List<ShipmentBulkItemRequest> items = request == null ? null : request.items();
        if (items == null || items.isEmpty()) {
            EffectiveSelection effective = shipmentSelections.effectiveTypes(shipmentId);
            items = effective.documentTypeIds().stream()
                    .map(id -> new ShipmentBulkItemRequest(id, null, null, null, null, null)).toList();
        }
        if (items.isEmpty()) {
            throw new BadRequestException("Select at least one document type.");
        }
        if (items.size() > MAX_ITEMS) {
            throw new BadRequestException("At most " + MAX_ITEMS + " document types can be generated at once.");
        }

        Shipment shipment = shipments.findPlainById(shipmentId).filter(Shipment::isActive)
                .orElseThrow(() -> new ResourceNotFoundException("Shipment not found: " + shipmentId));
        List<TableData> shipmentTables = resolveShipmentTables(shipmentId);

        List<UUID> typeIds = items.stream().map(ShipmentBulkItemRequest::documentTypeId).distinct().toList();
        Map<UUID, DocumentType> typesById = types.findAllById(typeIds).stream()
                .collect(Collectors.toMap(DocumentType::getId, Function.identity(), (a, b) -> a));
        Map<UUID, Readiness> readinessById = typesById.isEmpty() ? Map.of()
                : readiness.assess(typesById.values());

        Batch batch = new Batch(shipmentId, currentUser(), shipmentTables, shipment.getCustomValues(), typesById,
                readinessById, false);
        List<ShipmentBulkItemResult> results = new ArrayList<>(items.size());
        boolean completed = false;
        try {
            for (ShipmentBulkItemRequest item : items) {
                results.add(processItem(batch, item));
            }
            completed = true;
        } finally {
            // an Error escaping an item still leaves the request entry for the items already done (D-C)
            audit(shipmentId, "BULK_DOCUMENT_GENERATION", results, completed);
        }
        return new ShipmentBulkGenerationResponse(shipmentId, List.copyOf(results));
    }

    /**
     * Retries every eligible failed document of the shipment (spec 011 RETRY-ALL, DEC-12, DEC-15): FAILED, unsynced,
     * bulk-generated and linked to it, at most {@value #MAX_ITEMS} per call; one result item per candidate, by type
     * code then document id. It never creates a document. The duplicate rule (DUP) is kept: within a type the most
     * recent candidate is processed first, so when it is requeued it becomes the live document and every older
     * candidate of the type is left alone and reported as itself, {@code REJECTED}/{@code DOCUMENT_NO_LONGER_RETRYABLE}
     * (decision D-D); if it cannot be requeued the next one is tried. Candidates already blocked by a live document of
     * their type are not read at all. The shipment tables are resolved once; each
     * document is its own transaction through the same retry as the bulk request, so a failed item never affects the
     * others. Options apply to every document; the original PDF and signature options are not stored.
     *
     * @throws ResourceNotFoundException when the shipment is unknown or inactive
     */
    public ShipmentBulkGenerationResponse retryFailed(UUID shipmentId, ShipmentBulkRetryFailedRequest request) {
        Shipment shipment = shipments.findPlainById(shipmentId).filter(Shipment::isActive)
                .orElseThrow(() -> new ResourceNotFoundException("Shipment not found: " + shipmentId));
        List<GeneratedDocument> candidates = documents.findRetryFailedCandidates(shipmentId, DocumentStatus.FAILED,
                DocumentStatus.CANCELLED, PageRequest.of(0, MAX_ITEMS));
        List<ShipmentBulkItemResult> results = new ArrayList<>(candidates.size());
        if (candidates.isEmpty()) {
            audit(shipmentId, "BULK_DOCUMENT_RETRY_FAILED", results, true);
            return new ShipmentBulkGenerationResponse(shipmentId, List.of());
        }
        Boolean wantsPdf = request == null ? null : request.wantsPdf();
        UUID signatureId = request == null ? null : request.signatureId();
        Batch batch = new Batch(shipmentId, currentUser(), resolveShipmentTables(shipmentId),
                shipment.getCustomValues(), Map.of(), Map.of(), true);
        // most recent first within a type (the DUP precedence); the results keep the candidates' order
        List<Integer> processing = new ArrayList<>(candidates.size());
        for (int i = 0; i < candidates.size(); i++) {
            processing.add(i);
        }
        processing.sort(Comparator
                .comparing((Integer i) -> candidates.get(i).getDocumentType().getCode())
                .thenComparing(i -> candidates.get(i).getCreatedAt(),
                        Comparator.nullsFirst(Comparator.<Instant>naturalOrder()).reversed())
                .thenComparing(i -> candidates.get(i).getId(), Comparator.reverseOrder()));
        ShipmentBulkItemResult[] byCandidate = new ShipmentBulkItemResult[candidates.size()];
        boolean completed = false;
        try {
            for (int i : processing) {
                GeneratedDocument candidate = candidates.get(i);
                DocumentType type = candidate.getDocumentType();
                byCandidate[i] = retryCandidate(batch,
                        new ShipmentBulkItemRequest(type.getId(), null, wantsPdf, signatureId, null, null), type,
                        candidate);
            }
            completed = true;
        } finally {
            // the candidates done so far, in the candidates' order (D-C)
            Arrays.stream(byCandidate).filter(Objects::nonNull).forEach(results::add);
            audit(shipmentId, "BULK_DOCUMENT_RETRY_FAILED", results, completed);
        }
        return new ShipmentBulkGenerationResponse(shipmentId, List.copyOf(results));
    }

    /**
     * The retry of one candidate after the cheap duplicate read; the retry itself re-checks under the lock. A candidate
     * blocked by a live sibling of its type is not retried and is reported as itself (decision D-D).
     */
    private ShipmentBulkItemResult retryCandidate(Batch batch, ShipmentBulkItemRequest item, DocumentType type,
            GeneratedDocument candidate) {
        try {
            Optional<GeneratedDocument> blocking = BulkDuplicates.blocking(liveDocuments(batch.shipmentId(), type));
            if (blocking.isPresent()) {
                GeneratedDocument existing = blocking.get();
                if (existing.getId().equals(candidate.getId())) {
                    // a concurrent request already requeued (or finished) this very document
                    return withDocument(type, existing.getStatus() == DocumentStatus.PROCESSING
                            ? BulkItemOutcome.IN_PROGRESS : BulkItemOutcome.ALREADY_EXISTS, existing, false,
                            List.of(), null);
                }
                return blockedCandidate(type, candidate, List.of());
            }
            return retry(batch, item, type, candidate);
        } catch (RuntimeException e) {
            return failed(type, e, List.of());
        }
    }

    /** A shipment deactivated after the lookup is not found (404), as an unknown one is (AUD-19). */
    private List<TableData> resolveShipmentTables(UUID shipmentId) {
        List<TableData> tables;
        try {
            tables = dataResolver.resolveShipmentTables(shipmentId);
        } catch (DocumentGenerationException e) {
            if (shipments.findPlainById(shipmentId).filter(Shipment::isActive).isEmpty()) {
                throw new ResourceNotFoundException("Shipment not found: " + shipmentId);
            }
            throw e;
        }
        // The controller's strict check ran on the tables the shipment contributed then; a link added since (a
        // concurrent shipment update) must not put a table the caller cannot read into a snapshot (Spec 011 DL-21).
        dataAccess.requireTablesReadable(tables.stream().map(TableData::tableName).toList());
        return tables;
    }

    // ---- one item ----

    private ShipmentBulkItemResult processItem(Batch batch, ShipmentBulkItemRequest item) {
        DocumentType type = batch.typesById().get(item.documentTypeId());
        if (type == null) {
            return rejected(item.documentTypeId(), null, REASON_TYPE_NOT_FOUND, List.of());
        }
        try {
            List<GeneratedDocument> live = liveDocuments(batch.shipmentId(), type);

            Optional<GeneratedDocument> blocking = BulkDuplicates.blocking(live);
            if (blocking.isPresent()) {
                GeneratedDocument existing = blocking.get();
                return withDocument(type, existing.getStatus() == DocumentStatus.PROCESSING
                        ? BulkItemOutcome.IN_PROGRESS : BulkItemOutcome.ALREADY_EXISTS, existing, false, List.of(),
                        null);
            }
            Optional<GeneratedDocument> failed = BulkDuplicates.mostRecentFailed(live);
            return failed.isPresent() ? retry(batch, item, type, failed.get()) : create(batch, item, type);
        } catch (RuntimeException e) {
            return failed(type, e, List.of());
        }
    }

    private List<GeneratedDocument> liveDocuments(UUID shipmentId, DocumentType type) {
        return BulkDuplicates.live(documents.findByShipmentIdAndDocumentTypeIdAndActiveTrueAndStatusNot(shipmentId,
                type.getId(), DocumentStatus.CANCELLED));
    }

    private ShipmentBulkItemResult create(Batch batch, ShipmentBulkItemRequest item, DocumentType type) {
        Readiness state = batch.readinessById().get(type.getId());
        if (!type.isActive() || state == null || !state.ready()) {
            String reason = !type.isActive() ? DocumentTypeReadiness.REASON_TYPE_INACTIVE
                    : state == null ? DocumentTypeReadiness.REASON_NO_TEMPLATE : state.reason();
            return rejected(type, reason, List.of());
        }
        String format = chooseFormat(type, state.publishedFormats(), item.format());
        if (format == null) {
            return rejected(type, item.format() != null && !item.format().isBlank()
                    ? DocumentTypeReadiness.REASON_NO_TEMPLATE : REASON_FORMAT_REQUIRED, List.of());
        }
        if (item.signatureId() != null && signatures.resolveForStamping(item.signatureId(), batch.userId()) == null) {
            return rejected(type, REASON_SIGNATURE_NOT_OWNED, List.of());
        }
        List<SelectionRequest> selections = item.selections() == null ? List.of() : item.selections();
        if (!selections.isEmpty()) {
            String problem = selectionProblem(selections);
            if (problem != null) {
                return rejected(type, problem, List.of());
            }
        }

        Map<String, String> runtimeValues = RuntimeValuesPrecedence.merge(batch.customValues(),
                item.runtimeValues());
        CreateCommand command = new CreateCommand(batch.shipmentId(), type.getId(), format,
                Boolean.TRUE.equals(item.wantsPdf()), item.signatureId(), batch.userId(), runtimeValues, selections,
                batch.shipmentTables());
        RunOutcome<ItemDecision> run;
        try {
            // one transaction: the number, the document, the selections, the snapshot, the status and the outbox row
            run = runner.run(() -> executor.decideCreate(command), ItemDecision::mustRollBack);
        } catch (RuntimeException e) {
            return failed(type, e, List.of());
        }
        try {
            return afterCreate(batch, item, type, run);
        } catch (RuntimeException e) {
            return afterReportingFailure(batch, type, null, run, e, List.of());
        }
    }

    private ShipmentBulkItemResult afterCreate(Batch batch, ShipmentBulkItemRequest item, DocumentType type,
            RunOutcome<ItemDecision> run) {
        if (run.classification() == Classification.UNCERTAIN) {
            return uncertain(batch, type, List.of());
        }
        if (run.bodyFailure() != null) {
            return failed(type, run.bodyFailure(), List.of());
        }
        ItemDecision decision = run.result();
        if (decision == null || rolledBackUnasked(run, decision)) {
            return failed(type, null, List.of());
        }
        return switch (decision.outcome()) {
            case QUEUED -> withDocument(type, BulkItemOutcome.QUEUED, decision.document(), false, List.of(), null);
            case IN_PROGRESS -> withDocument(type, BulkItemOutcome.IN_PROGRESS, decision.document(), false,
                    List.of(), null);
            case ALREADY_EXISTS -> withDocument(type, BulkItemOutcome.ALREADY_EXISTS, decision.document(), false,
                    List.of(), null);
            // only the locked re-check saw this FAILED document: it is retried, never duplicated (DUP); the create
            // transaction was rolled back (no number consumed), and the retry is its own transaction, run once
            case EXISTING_FAILED -> retry(batch, item, type, decision.document());
            case REJECTED -> rejected(type, decision.reason(), List.of());
            case REQUEUED, LOST_RACE -> failed(type, null, List.of());
        };
    }

    private ShipmentBulkItemResult retry(Batch batch, ShipmentBulkItemRequest item, DocumentType type,
            GeneratedDocument failed) {
        List<String> ignored = ignoredOptions(item);
        // A retry keeps its template version and number, so no template or numbering readiness applies here
        if (!type.isActive()) {
            return rejected(type, DocumentTypeReadiness.REASON_TYPE_INACTIVE, ignored);
        }
        if (item.signatureId() != null && signatures.resolveForStamping(item.signatureId(), batch.userId()) == null) {
            return rejected(type, REASON_SIGNATURE_NOT_OWNED, ignored);
        }
        try {
            dataAccess.requireDocumentDataReadable(failed.getId());
        } catch (AccessDeniedException e) {
            return rejected(type, REASON_DATA_NOT_READABLE, ignored);
        }

        RetryCommand command = new RetryCommand(batch.shipmentId(), failed.getId(), batch.userId(),
                Boolean.TRUE.equals(item.wantsPdf()), item.signatureId(), batch.shipmentTables(), type.getId());
        RunOutcome<ItemDecision> run;
        try {
            // the snapshot refresh, the requeue and the outbox row commit or roll back together
            run = runner.run(() -> executor.decideRetry(command), ItemDecision::mustRollBack);
        } catch (RuntimeException e) {
            return failed(type, e, ignored);
        }
        try {
            return afterRetry(batch, type, failed, ignored, run);
        } catch (RuntimeException e) {
            return afterReportingFailure(batch, type, failed, run, e, ignored);
        }
    }

    /**
     * Mapping a finished transaction to a result failed (AUD-23). An item that committed, or may have, is never
     * reported as failed: its documents are re-read as for an unknown commit outcome. Otherwise nothing committed and
     * the item failed. {@code candidate} is the document a retry named, null for a creation.
     */
    private ShipmentBulkItemResult afterReportingFailure(Batch batch, DocumentType type, GeneratedDocument candidate,
            RunOutcome<ItemDecision> run, RuntimeException e, List<String> ignored) {
        if (run.classification() != Classification.CONFIRMED_ROLLBACK) {
            log.warn("Reporting a bulk item of type {} that may have committed failed ({})", type.getId(),
                    e.getClass().getSimpleName());
            return uncertain(batch, type, candidate, ignored);
        }
        return failed(type, e, ignored);
    }

    private ShipmentBulkItemResult afterRetry(Batch batch, DocumentType type, GeneratedDocument failed,
            List<String> ignored, RunOutcome<ItemDecision> run) {
        if (run.classification() == Classification.UNCERTAIN) {
            return uncertain(batch, type, failed, ignored);
        }
        if (isOptimisticLockFailure(run.bodyFailure())) {
            // another request changed the document first: the document is theirs
            return afterLostRace(batch, type, failed, ignored);
        }
        if (run.bodyFailure() != null) {
            return failed(type, run.bodyFailure(), ignored);
        }
        ItemDecision decision = run.result();
        if (decision == null || rolledBackUnasked(run, decision)) {
            return failed(type, null, ignored);
        }
        if (batch.retryAll() && isSibling(decision, failed)) {
            // the lock-time duplicate check found a live sibling: retry-all reports the candidate itself (D-D)
            return blockedCandidate(type, failed, ignored);
        }
        return switch (decision.outcome()) {
            case REQUEUED -> withDocument(type, BulkItemOutcome.REQUEUED, decision.document(), decision.refreshed(),
                    ignored, null);
            case IN_PROGRESS -> withDocument(type, BulkItemOutcome.IN_PROGRESS, decision.document(), false, ignored,
                    null);
            case ALREADY_EXISTS -> withDocument(type, BulkItemOutcome.ALREADY_EXISTS, decision.document(), false,
                    ignored, null);
            case REJECTED -> decision.document() == null
                    ? rejected(type, decision.reason(), ignored)
                    : withDocument(type, BulkItemOutcome.REJECTED, decision.document(), false, ignored,
                            decision.reason());
            // the document being retried by the winner is the one this item found
            case LOST_RACE -> afterLostRace(batch, type, failed, ignored);
            case QUEUED, EXISTING_FAILED -> failed(type, null, ignored);
        };
    }

    /**
     * A lost optimistic race, after a confirmed rollback (spec 011 RETRY, decisions S07-D10): the pre-lock entity is
     * stale, so the document is re-read by id and reported as it is now. Missing or not linked to this shipment: no
     * document is reported (R1); inactive or cancelled: rejected with its fields; otherwise in progress (the winner's
     * state). If the re-read fails, only the document id is reported.
     */
    private ShipmentBulkItemResult afterLostRace(Batch batch, DocumentType type, GeneratedDocument failed,
            List<String> ignored) {
        GeneratedDocument current;
        boolean linked;
        try {
            current = documents.findById(failed.getId()).orElse(null);
            // the shipment association is lazy and no session is open: a failure here takes the fallback below
            linked = current != null && isLinkedTo(current, batch.shipmentId());
        } catch (RuntimeException e) {
            log.warn("Re-reading document of type {} after a lost race failed ({})", type.getId(),
                    e.getClass().getSimpleName());
            return new ShipmentBulkItemResult(type.getId(), type.getCode(), BulkItemOutcome.IN_PROGRESS, false,
                    failed.getId(), null, null, null, null, null, null, false, ignored, null);
        }
        if (!linked) {
            return rejected(type, ShipmentBulkItemExecutor.REASON_NO_LONGER_RETRYABLE, ignored);
        }
        if (!current.isActive() || current.getStatus() == DocumentStatus.CANCELLED) {
            return withDocument(type, BulkItemOutcome.REJECTED, current, false, ignored,
                    ShipmentBulkItemExecutor.REASON_NO_LONGER_RETRYABLE);
        }
        if (current.getStatus() == DocumentStatus.FAILED
                && Objects.equals(current.getGenerationAttempts(), failed.getGenerationAttempts())) {
            // nobody requeued it (the optimistic conflict was elsewhere): it is still to be retried (decision Q-LR)
            return new ShipmentBulkItemResult(type.getId(), type.getCode(), BulkItemOutcome.FAILED_TO_QUEUE, true,
                    null, null, null, null, null, null, null, false, ignored, REASON_TRANSIENT_CONFLICT);
        }
        return withDocument(type, BulkItemOutcome.IN_PROGRESS, current, false, ignored, null);
    }

    private static boolean isSibling(ItemDecision decision, GeneratedDocument candidate) {
        return (decision.outcome() == ItemDecision.Outcome.IN_PROGRESS
                || decision.outcome() == ItemDecision.Outcome.ALREADY_EXISTS)
                && decision.document() != null && !candidate.getId().equals(decision.document().getId());
    }

    /** Spring's and JPA's optimistic-lock exceptions, also when wrapped (AUD-23). */
    private static boolean isOptimisticLockFailure(Throwable error) {
        Throwable current = error;
        for (int depth = 0; current != null && depth < 16; depth++) {
            if (current instanceof OptimisticLockingFailureException
                    || current instanceof jakarta.persistence.OptimisticLockException) {
                return true;
            }
            current = current.getCause() == current ? null : current.getCause();
        }
        return false;
    }

    private static boolean isLinkedTo(GeneratedDocument document, UUID shipmentId) {
        return document.getShipment() != null && shipmentId.equals(document.getShipment().getId());
    }

    /**
     * The transaction was rolled back although the body did not ask for it (for example a rollback-only flag left by a
     * swallowed exception): whatever the decision says, nothing was committed, so it cannot be reported.
     */
    private static boolean rolledBackUnasked(RunOutcome<ItemDecision> run, ItemDecision decision) {
        return run.classification() == Classification.CONFIRMED_ROLLBACK && !decision.mustRollBack();
    }

    /**
     * The commit's result is unknown (DEC-03, DEC-14): re-read the persisted documents of the shipment and type. A
     * blocking document is reported as it is now, never as queued; a missing one proves nothing, so the item says the
     * outcome is uncertain and may be resubmitted (the duplicate rule makes that safe).
     */
    private ShipmentBulkItemResult uncertain(Batch batch, DocumentType type, GeneratedDocument candidate,
            List<String> ignored) {
        if (batch.retryAll() && candidate != null) {
            return uncertainCandidate(batch, type, candidate, ignored);
        }
        return uncertain(batch, type, ignored);
    }

    /**
     * Retry-all's form of the uncertain-commit rule (decision Q-UC): the named document is re-read and reported as
     * itself, never a sibling. PROCESSING: in progress; any other live status but FAILED: already exists; otherwise
     * (still FAILED, gone, inactive, unlinked or unreadable) the outcome stays uncertain and the call may be repeated.
     */
    private ShipmentBulkItemResult uncertainCandidate(Batch batch, DocumentType type, GeneratedDocument candidate,
            List<String> ignored) {
        log.warn("Retry of a document of type {} has an uncertain commit outcome", type.getId());
        try {
            GeneratedDocument current = documents.findById(candidate.getId()).orElse(null);
            if (current != null && current.isActive() && current.getStatus() != DocumentStatus.CANCELLED
                    && current.getStatus() != DocumentStatus.FAILED && isLinkedTo(current, batch.shipmentId())) {
                return withDocument(type, current.getStatus() == DocumentStatus.PROCESSING
                        ? BulkItemOutcome.IN_PROGRESS : BulkItemOutcome.ALREADY_EXISTS, current, false, ignored, null);
            }
        } catch (RuntimeException e) {
            log.warn("Re-reading a document of type {} failed ({})", type.getId(), e.getClass().getSimpleName());
        }
        return new ShipmentBulkItemResult(type.getId(), type.getCode(), BulkItemOutcome.FAILED_TO_QUEUE, true, null,
                null, null, null, null, null, null, false, ignored, REASON_COMMIT_OUTCOME_UNCERTAIN);
    }

    private ShipmentBulkItemResult uncertain(Batch batch, DocumentType type, List<String> ignored) {
        log.warn("Bulk item for document type {} has an uncertain commit outcome", type.getId());
        try {
            Optional<GeneratedDocument> blocking = BulkDuplicates.blocking(liveDocuments(batch.shipmentId(), type));
            if (blocking.isPresent()) {
                GeneratedDocument existing = blocking.get();
                return withDocument(type, existing.getStatus() == DocumentStatus.PROCESSING
                        ? BulkItemOutcome.IN_PROGRESS : BulkItemOutcome.ALREADY_EXISTS, existing, false, ignored,
                        null);
            }
        } catch (RuntimeException e) {
            log.warn("Re-reading the documents of type {} failed ({})", type.getId(), e.getClass().getSimpleName());
        }
        return new ShipmentBulkItemResult(type.getId(), type.getCode(), BulkItemOutcome.FAILED_TO_QUEUE, true, null,
                null, null, null, null, null, null, false, ignored, REASON_COMMIT_OUTCOME_UNCERTAIN);
    }

    // ---- decisions ----

    /**
     * The format to generate, or null: a supplied one must be published; otherwise the type's active default
     * template's format when published (the choice {@code create} makes), else the only published format.
     */
    private static String chooseFormat(DocumentType type, List<String> published, String requested) {
        if (requested != null && !requested.isBlank()) {
            String format = requested.trim().toUpperCase();
            return published.contains(format) ? format : null;
        }
        Template template = type.getDefaultTemplate();
        if (template != null && template.isActive() && template.getFormat() != null) {
            String format = template.getFormat().toUpperCase();
            if (published.contains(format)) {
                return format;
            }
        }
        return published.size() == 1 ? published.get(0) : null;
    }

    private String selectionProblem(List<SelectionRequest> selections) {
        try {
            selectionRules.requireSelectionsUsableForGeneration(selections);
            return null;
        } catch (AccessDeniedException e) {
            return REASON_SELECTION_NOT_AUTHORIZED;
        } catch (MissingSelectedRowsException e) {
            return REASON_SELECTION_ROWS_MISSING;
        } catch (RuntimeException e) {
            return REASON_SELECTION_INVALID;
        }
    }

    private static List<String> ignoredOptions(ShipmentBulkItemRequest item) {
        List<String> ignored = new ArrayList<>(3);
        if (item.selections() != null && !item.selections().isEmpty()) {
            ignored.add("selections");
        }
        if (item.format() != null && !item.format().isBlank()) {
            ignored.add("format");
        }
        if (item.runtimeValues() != null && !item.runtimeValues().isEmpty()) {
            ignored.add("runtimeValues");
        }
        return ignored;
    }

    // ---- results ----

    private static ShipmentBulkItemResult rejected(DocumentType type, String reason, List<String> ignored) {
        return rejected(type.getId(), type.getCode(), reason, ignored);
    }

    private static ShipmentBulkItemResult rejected(UUID typeId, String code, String reason, List<String> ignored) {
        return new ShipmentBulkItemResult(typeId, code, BulkItemOutcome.REJECTED, false, null, null, null, null,
                null, null, null, false, ignored, reason);
    }

    /** A retry-all candidate a live sibling of its type blocks: rejected, with the candidate's own fields (D-D). */
    private static ShipmentBulkItemResult blockedCandidate(DocumentType type, GeneratedDocument candidate,
            List<String> ignored) {
        return withDocument(type, BulkItemOutcome.REJECTED, candidate, false, ignored,
                ShipmentBulkItemExecutor.REASON_NO_LONGER_RETRYABLE);
    }

    private static ShipmentBulkItemResult withDocument(DocumentType type, BulkItemOutcome outcome,
            GeneratedDocument document, boolean refreshed, List<String> ignored, String reason) {
        return new ShipmentBulkItemResult(type.getId(), type.getCode(), outcome, false, document.getId(),
                document.getDocumentNumber(), document.getStatus() == null ? null : document.getStatus().name(),
                document.getGenerationAttempts(), document.getCreatedAt(), document.getCreatedBy(),
                document.isBulkGenerated() ? BulkOrigin.BULK : BulkOrigin.OTHER, refreshed, ignored, reason);
    }

    /**
     * A typed failure of the item's transaction (see {@link BulkFailureClassifier}). {@code error} null means the
     * transaction was rolled back for a reason the body did not report. No exception text is returned or logged.
     */
    private static ShipmentBulkItemResult failed(DocumentType type, Throwable error, List<String> ignored) {
        BulkFailureClassifier.Failure failure = error == null
                ? new BulkFailureClassifier.Failure(BulkItemOutcome.FAILED_TO_QUEUE, REASON_UNEXPECTED_ERROR, false)
                : BulkFailureClassifier.classify(error);
        log.warn("Bulk item for document type {} did not queue ({}, {})", type.getId(),
                error == null ? "rolled back" : error.getClass().getSimpleName(), failure.reason());
        if (failure.outcome() == BulkItemOutcome.REJECTED) {
            return rejected(type, failure.reason(), ignored);
        }
        return new ShipmentBulkItemResult(type.getId(), type.getCode(), failure.outcome(), failure.retryable(), null,
                null, null, null, null, null, null, false, ignored, failure.reason());
    }

    // ---- request-level ----

    private static String currentUser() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication == null ? null : authentication.getName();
    }

    /**
     * One entry per request: the shipment and the type codes per outcome (the type id for an unknown type), never
     * contents. {@code completed} false (an {@code Error} interrupted the request) adds {@code "interrupted": true}.
     * Best effort: the items are already committed (D-F).
     */
    private void audit(UUID shipmentId, String action, List<ShipmentBulkItemResult> results, boolean completed) {
        Map<String, List<String>> byOutcome = new TreeMap<>();
        for (ShipmentBulkItemResult result : results) {
            byOutcome.computeIfAbsent(result.outcome().name(), k -> new ArrayList<>())
                    .add(result.documentTypeCode() != null ? result.documentTypeCode()
                            : String.valueOf(result.documentTypeId()));
        }
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("items", results.size());
        summary.put("outcomes", byOutcome);
        if (!completed) {
            summary.put("interrupted", true);
        }
        try {
            auditLogService.logAction("Shipment", shipmentId.toString(), action, null, summary);
        } catch (RuntimeException e) {
            log.warn("Bulk generation audit entry failed for shipment {}", shipmentId);
        }
        log.info("Bulk generation for shipment {}: {}", shipmentId, byOutcome.entrySet().stream()
                .map(e -> e.getKey() + "=" + e.getValue().size()).collect(Collectors.joining(",")));
    }
}
