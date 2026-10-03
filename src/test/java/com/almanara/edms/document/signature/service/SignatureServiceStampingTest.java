package com.almanara.edms.document.signature.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.document.signature.entity.Signature;
import com.almanara.edms.document.signature.mapper.SignatureMapper;
import com.almanara.edms.document.signature.repository.SignatureRepository;
import com.almanara.edms.file.service.FileStorageService;

/** H1: the owner-aware stamping resolver. */
class SignatureServiceStampingTest {

    private final SignatureRepository repository = mock(SignatureRepository.class);
    private final SignatureService service = new SignatureService(repository, mock(SignatureMapper.class),
            mock(FileStorageService.class), mock(AuditLogService.class));
    private final UUID id = UUID.randomUUID();

    private Signature signature(boolean active, String storageKey) {
        Signature sig = new Signature();
        sig.setId(id);
        sig.setActive(active);
        sig.setStorageKey(storageKey);
        sig.setOwnerUsername("alice");
        return sig;
    }

    @Test
    void ownerGetsTheirActiveSignature() {
        Signature sig = signature(true, "signatures/a.png");
        when(repository.findByIdAndOwnerUsernameAndActiveTrue(id, "alice")).thenReturn(Optional.of(sig));

        assertThat(service.resolveForStamping(id, "alice")).isSameAs(sig);
    }

    @Test
    void foreignSignatureResolvesToNull() {
        when(repository.findByIdAndOwnerUsernameAndActiveTrue(id, "bob")).thenReturn(Optional.empty());

        assertThat(service.resolveForStamping(id, "bob")).isNull();
        verify(repository, never()).findById(id);
    }

    @Test
    void inactiveOrImagelessSignatureResolvesToNull() {
        when(repository.findByIdAndOwnerUsernameAndActiveTrue(id, "alice"))
                .thenReturn(Optional.of(signature(false, "signatures/a.png")));
        assertThat(service.resolveForStamping(id, "alice")).isNull();

        when(repository.findByIdAndOwnerUsernameAndActiveTrue(id, "alice"))
                .thenReturn(Optional.of(signature(true, null)));
        assertThat(service.resolveForStamping(id, "alice")).isNull();
    }

    @Test
    void usernameIsNormalizedLikeTheStoredOwner() {
        Signature sig = signature(true, "signatures/a.png");
        when(repository.findByIdAndOwnerUsernameAndActiveTrue(id, "alice")).thenReturn(Optional.of(sig));

        assertThat(service.resolveForStamping(id, "  Alice ")).isSameAs(sig);
    }

    @Test
    void nullInputsResolveToNullWithoutLookup() {
        assertThat(service.resolveForStamping(null, "alice")).isNull();
        assertThat(service.resolveForStamping(id, null)).isNull();
        assertThat(service.resolveForStamping(id, " ")).isNull();
        verify(repository, never()).findByIdAndOwnerUsernameAndActiveTrue(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any());
    }
}
