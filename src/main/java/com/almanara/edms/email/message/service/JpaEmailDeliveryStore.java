package com.almanara.edms.email.message.service;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.almanara.edms.common.outbox.service.OutboxMessagePublisher;
import com.almanara.edms.document.generated.GeneratedDocumentRepository;
import com.almanara.edms.document.generated.GeneratedDocumentStorageKeys;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.email.delivery.EmailDeliveryMessage;
import com.almanara.edms.email.delivery.EmailDeliveryStore;
import com.almanara.edms.email.delivery.OutgoingEmail;
import com.almanara.edms.email.message.entity.EmailAttachment;
import com.almanara.edms.email.message.entity.EmailMessage;
import com.almanara.edms.email.message.entity.EmailRecipient;
import com.almanara.edms.email.message.repository.EmailMessageRepository;
import com.almanara.edms.file.dto.FileDownloadResponse;
import com.almanara.edms.file.service.FileStorageService;

import lombok.extern.slf4j.Slf4j;

/**
 * {@link EmailDeliveryStore} over {@code email_messages}.
 * <ul>
 * <li>claim: a conditional QUEUED → PROCESSING update (its own short transaction), then a read-only load; attachment
 * bytes are read from storage outside any transaction and must still match their queue-time snapshot.</li>
 * <li>A worker that dies mid-send leaves the email PROCESSING: {@link #recoverStaleProcessing()} returns it to
 * QUEUED with a fresh outbox event once its lease has passed, or fails it after too many attempts.</li>
 * </ul>
 */
@Slf4j
@Service
public class JpaEmailDeliveryStore implements EmailDeliveryStore {

    static final int MAX_ERROR_LENGTH = 1000;

    private final EmailMessageRepository repository;
    private final GeneratedDocumentRepository documents;
    private final FileStorageService storage;
    private final OutboxMessagePublisher outbox;
    private final TransactionTemplate readTransaction;
    private final TransactionTemplate writeTransaction;
    private final long leaseMinutes;
    private final int maxAttempts;

    public JpaEmailDeliveryStore(EmailMessageRepository repository, GeneratedDocumentRepository documents,
            FileStorageService storage, OutboxMessagePublisher outbox, PlatformTransactionManager transactionManager,
            // The lease must exceed the worst-case duration of one send, or recovery re-queues an email still being
            // sent: with the Graph SDK defaults (100 s call timeout, 3 retries waiting up to 180 s) that is ~16 min.
            @Value("${app.email.processing-lease-minutes:30}") long leaseMinutes,
            @Value("${app.email.max-attempts:5}") int maxAttempts) {
        this.repository = repository;
        this.documents = documents;
        this.storage = storage;
        this.outbox = outbox;
        this.readTransaction = new TransactionTemplate(transactionManager);
        this.readTransaction.setReadOnly(true);
        this.writeTransaction = new TransactionTemplate(transactionManager);
        this.leaseMinutes = leaseMinutes;
        this.maxAttempts = maxAttempts;
    }

    // ==================== EmailDeliveryStore ====================

    @Override
    public Optional<OutgoingEmail> claim(UUID emailId) {
        if (repository.claim(emailId, Instant.now()) == 0) {
            return Optional.empty();
        }
        try {
            Loaded loaded = readTransaction.execute(status -> load(emailId));
            List<OutgoingEmail.Attachment> files = new ArrayList<>();
            for (AttachmentSnapshot snapshot : loaded.attachments()) {
                String changed = changedSinceQueued(snapshot);
                if (changed != null) {
                    log.warn("Email {} not sent: {}", emailId, changed);
                    markFailed(emailId, changed);
                    return Optional.empty();
                }
                FileDownloadResponse file = storage.downloadFile(
                        GeneratedDocumentStorageKeys.require(snapshot.storageKey()));
                byte[] bytes = file.content();
                if (bytes == null || bytes.length != snapshot.sizeBytes()) {
                    String reason = "Attached file " + snapshot.fileName() + " no longer matches the queued size";
                    markFailed(emailId, reason);
                    return Optional.empty();
                }
                String sha256 = sha256(bytes);
                writeTransaction.executeWithoutResult(status -> repository.recordAttachmentHash(snapshot.id(), sha256));
                files.add(new OutgoingEmail.Attachment(snapshot.fileName(), snapshot.mimeType(), bytes));
            }
            return Optional.of(new OutgoingEmail(emailId, loaded.senderMailbox(), loaded.to(), loaded.cc(),
                    loaded.bcc(), loaded.subject(), loaded.bodyHtml(), loaded.bodyText(), files));
        } catch (RuntimeException e) {
            release(emailId); // e.g. storage unavailable: let the retry claim it again
            throw e;
        }
    }

    @Override
    public void release(UUID emailId) {
        repository.release(emailId, Instant.now());
    }

    @Override
    public void markSent(UUID emailId, String provider, String providerMessageId) {
        if (repository.markSent(emailId, provider, providerMessageId, Instant.now()) == 0) {
            log.warn("Email {} was sent but is no longer PROCESSING; its status was left as is", emailId);
        }
    }

    @Override
    public void markFailed(UUID emailId, String reason) {
        repository.markFailed(emailId, truncate(reason), Instant.now());
    }

    // ==================== crash recovery ====================

    /**
     * Returns deliveries whose worker died mid-send (PROCESSING past the lease) to QUEUED with a new outbox event, or
     * fails them once they used {@code app.email.max-attempts}. Safe on every instance: rows are skip-locked.
     */
    @Scheduled(fixedDelayString = "${app.email.recovery-interval-ms:60000}")
    @Transactional
    public void recoverStaleProcessing() {
        Instant now = Instant.now();
        for (UUID emailId : repository.findAndLockStaleProcessing(now.minus(leaseMinutes, ChronoUnit.MINUTES))) {
            int attempts = repository.findById(emailId).map(EmailMessage::getAttempts).orElse(0);
            if (attempts >= maxAttempts) {
                repository.markFailed(emailId, "Delivery did not complete after " + attempts + " attempts", now);
                log.error("Email {} failed: still PROCESSING after {} attempts", emailId, attempts);
            } else {
                repository.release(emailId, now);
                outbox.enqueue(emailId, OutboxMessagePublisher.EMAIL,
                        new EmailDeliveryMessage(UUID.randomUUID(), emailId));
                log.warn("Email {} was stuck PROCESSING (attempt {}): queued again", emailId, attempts);
            }
        }
    }

    // ==================== helpers ====================

    private record AttachmentSnapshot(UUID id, UUID documentId, String documentVersion, String storageKey,
            String fileName, String mimeType, long sizeBytes) {
    }

    private record Loaded(String senderMailbox, List<OutgoingEmail.Address> to, List<OutgoingEmail.Address> cc,
            List<OutgoingEmail.Address> bcc, String subject, String bodyHtml, String bodyText,
            List<AttachmentSnapshot> attachments) {
    }

    private Loaded load(UUID emailId) {
        EmailMessage email = repository.findById(emailId).orElseThrow(
                () -> new IllegalStateException("Claimed email " + emailId + " disappeared"));
        List<OutgoingEmail.Address> to = new ArrayList<>();
        List<OutgoingEmail.Address> cc = new ArrayList<>();
        List<OutgoingEmail.Address> bcc = new ArrayList<>();
        for (EmailRecipient recipient : email.getRecipients()) {
            OutgoingEmail.Address address = new OutgoingEmail.Address(recipient.getAddress(),
                    recipient.getDisplayName());
            switch (recipient.getType()) {
                case TO -> to.add(address);
                case CC -> cc.add(address);
                case BCC -> bcc.add(address);
            }
        }
        List<AttachmentSnapshot> attachments = new ArrayList<>();
        for (EmailAttachment a : email.getAttachments()) {
            attachments.add(new AttachmentSnapshot(a.getId(), a.getDocumentId(), a.getDocumentVersion(),
                    a.getStorageKey(), a.getFileName(), a.getMimeType(), a.getSizeBytes()));
        }
        return new Loaded(email.getSenderMailbox(), to, cc, bcc, email.getSubject(), email.getBodyHtml(),
                email.getBodyText(), attachments);
    }

    /** Why the attached document may no longer be sent as queued, or null when it is unchanged. */
    private String changedSinceQueued(AttachmentSnapshot snapshot) {
        if (snapshot.documentId() == null) { // the document was purged after queueing (ON DELETE SET NULL)
            return "Attached document " + snapshot.fileName() + " no longer exists";
        }
        GeneratedDocument document = documents.findById(snapshot.documentId()).orElse(null);
        if (document == null || !document.isActive()) {
            return "Attached document " + snapshot.documentId() + " no longer exists";
        }
        if (document.getFileSize() == null
                || !Objects.equals(document.getStorageKey(), snapshot.storageKey())
                || document.getFileSize() != snapshot.sizeBytes()
                || !Objects.equals(document.getDocumentVersion(), snapshot.documentVersion())) {
            return "Attached document " + document.getDocumentNumber() + " changed since the email was queued ("
                    + snapshot.documentVersion() + " -> " + document.getDocumentVersion() + ")";
        }
        return null;
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String truncate(String reason) {
        if (reason == null || reason.length() <= MAX_ERROR_LENGTH) {
            return reason;
        }
        return reason.substring(0, MAX_ERROR_LENGTH);
    }
}
