package com.almanara.edms.document.signature.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;
import org.mockito.InOrder;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronizationUtils;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.exception.ConflictException;
import com.almanara.edms.common.web.CapturedLogs;
import com.almanara.edms.common.web.GlobalExceptionHandler;
import com.almanara.edms.document.signature.entity.Signature;
import com.almanara.edms.document.signature.mapper.SignatureMapper;
import com.almanara.edms.document.signature.repository.SignatureRepository;
import com.almanara.edms.file.dto.FileUploadResponse;
import com.almanara.edms.file.service.FileStorageService;

/** F1 + F6: the signature image follows the database outcome of create and purge, and its key stays out of logs. */
class SignatureServiceStorageCleanupTest {

    private static final String KEY = "signatures/secret-KEY-123.png";

    private final SignatureRepository repository = mock(SignatureRepository.class);
    private final FileStorageService storage = mock(FileStorageService.class);
    private final AuditLogService audit = mock(AuditLogService.class);
    private final SignatureService service = new SignatureService(repository,
            Mappers.getMapper(SignatureMapper.class), storage, audit);
    private final UUID id = UUID.randomUUID();
    private Signature signature;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.getContext()
                .setAuthentication(new UsernamePasswordAuthenticationToken("alice", null, List.of()));
        when(storage.detectContentType(any(org.springframework.web.multipart.MultipartFile.class)))
                .thenCallRealMethod();
        when(storage.uploadFile(any(org.springframework.web.multipart.MultipartFile.class), anyString()))
                .thenReturn(new FileUploadResponse("s.png", KEY, null, "image/png", 10L, "ok"));
        when(repository.save(any())).thenAnswer(inv -> {
            Signature saved = inv.getArgument(0);
            saved.setId(UUID.randomUUID());
            return saved;
        });

        signature = new Signature();
        signature.setId(id);
        signature.setLabel("My signature");
        signature.setStorageKey(KEY);
        signature.setOwnerUsername("alice");
        signature.setActive(false);
        when(repository.findByIdAndOwnerUsername(id, "alice")).thenReturn(Optional.of(signature));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    private MockMultipartFile image() throws Exception {
        return new MockMultipartFile("file", "sig", "image/png", SignatureImageTestSupport.png(200, 80));
    }

    // ------------------------------------------------------------ create

    @Test
    void aRolledBackCreateDeletesTheUploadedImage() throws Exception {
        TransactionSynchronizationManager.initSynchronization();
        doThrow(new RuntimeException("db down")).when(repository).save(any());

        assertThatThrownBy(() -> service.create("sig", false, image())).isInstanceOf(RuntimeException.class);
        TransactionSynchronizationUtils.triggerAfterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);

        verify(storage).deleteFile(KEY);
    }

    @Test
    void aCommittedCreateKeepsTheUploadedImage() throws Exception {
        TransactionSynchronizationManager.initSynchronization();

        service.create("sig", false, image());
        TransactionSynchronizationUtils.triggerAfterCommit();
        TransactionSynchronizationUtils.triggerAfterCompletion(TransactionSynchronization.STATUS_COMMITTED);

        verify(storage, never()).deleteFile(anyString());
    }

    // ------------------------------------------------------------ purge

    @Test
    void purgeDeletesTheRowFlushesAuditsAndOnlyThenDeletesTheObject() {
        service.purge(id);

        InOrder order = inOrder(repository, audit, storage);
        order.verify(repository).delete(signature);
        order.verify(repository).flush();
        order.verify(audit).logAction(eq("Signature"), eq(id.toString()), eq("PURGE"), eq("My signature"),
                isNull());
        order.verify(storage).deleteFile(KEY);
    }

    @Test
    void aFailingFlushNeverDeletesTheObject() {
        doThrow(new RuntimeException("flush failed")).when(repository).flush();

        assertThatThrownBy(() -> service.purge(id)).isInstanceOf(RuntimeException.class);

        verify(storage, never()).deleteFile(anyString());
        verify(audit, never()).logAction(anyString(), anyString(), anyString(), any(), any());
    }

    @Test
    void aFailingAuditNeverDeletesTheObject() {
        doThrow(new RuntimeException("audit failed")).when(audit).logAction(anyString(), anyString(), anyString(),
                any(), any());

        assertThatThrownBy(() -> service.purge(id)).isInstanceOf(RuntimeException.class);

        verify(storage, never()).deleteFile(anyString());
    }

    @Test
    void anActiveSignatureIsStillRefusedBeforeAnyChange() {
        signature.setActive(true);

        assertThatThrownBy(() -> service.purge(id)).isInstanceOf(ConflictException.class);

        verify(repository, never()).delete(any(Signature.class));
        verify(storage, never()).deleteFile(anyString());
    }

    @Test
    void aStoreFailureIsAConflictWithoutTheKeyOrTheStoreMessageAndLogsTheClassOnly() {
        RuntimeException failure = new RuntimeException("R2 failed for " + KEY + " secret-name.xlsx");
        doThrow(failure).when(storage).deleteFile(KEY);

        try (CapturedLogs logs = new CapturedLogs(SignatureService.class)) {
            assertThatThrownBy(() -> service.purge(id)).isInstanceOf(ConflictException.class)
                    .hasMessage("Failed to delete signature image from storage.")
                    .hasCause(failure);

            assertThat(logs.text()).contains("RuntimeException").doesNotContain("secret-KEY-123")
                    .doesNotContain("secret-name.xlsx");
        }
        ConflictException thrown = new ConflictException("Failed to delete signature image from storage.", failure);
        assertThat(new GlobalExceptionHandler().handleConflict(thrown, new MockHttpServletRequest()).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);
    }
}
