package com.almanara.edms.document.engine.service;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;

import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.generated.entity.GeneratedDocument.DocumentStatus;

/**
 * The duplicate rule of bulk generation (spec 011 DUP), shared by the orchestrator's cheap pre-read and the
 * executor's re-check under the shipment lock. Only active, non-cancelled documents count. Precedence: any PROCESSING,
 * then any non-FAILED (including DRAFT), then the most recent FAILED one (to retry); each time the most recent wins.
 */
final class BulkDuplicates {

    private static final Comparator<GeneratedDocument> BY_CREATION = Comparator.comparing(
            GeneratedDocument::getCreatedAt, Comparator.nullsFirst(Comparator.<Instant>naturalOrder()));

    private BulkDuplicates() {
    }

    /** The documents that count: active and not cancelled. */
    static List<GeneratedDocument> live(List<GeneratedDocument> found) {
        return found.stream().filter(d -> d.isActive() && d.getStatus() != DocumentStatus.CANCELLED).toList();
    }

    static Optional<GeneratedDocument> processing(List<GeneratedDocument> live) {
        return mostRecent(live, d -> d.getStatus() == DocumentStatus.PROCESSING);
    }

    /** PROCESSING first, else the most recent document that is neither PROCESSING nor FAILED. */
    static Optional<GeneratedDocument> blocking(List<GeneratedDocument> live) {
        Optional<GeneratedDocument> inProgress = processing(live);
        return inProgress.isPresent() ? inProgress : mostRecent(live, d -> d.getStatus() != DocumentStatus.FAILED);
    }

    static Optional<GeneratedDocument> mostRecentFailed(List<GeneratedDocument> live) {
        return mostRecent(live, d -> d.getStatus() == DocumentStatus.FAILED);
    }

    private static Optional<GeneratedDocument> mostRecent(List<GeneratedDocument> live,
            Predicate<GeneratedDocument> filter) {
        return live.stream().filter(filter).max(BY_CREATION);
    }
}
