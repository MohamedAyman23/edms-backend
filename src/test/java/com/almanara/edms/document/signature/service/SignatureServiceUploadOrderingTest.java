package com.almanara.edms.document.signature.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.document.signature.entity.Signature;
import com.almanara.edms.document.signature.mapper.SignatureMapper;
import com.almanara.edms.document.signature.repository.SignatureRepository;
import com.almanara.edms.file.dto.FileUploadResponse;
import com.almanara.edms.file.service.FileStorageService;
import com.almanara.edms.file.service.RecordingTransactionManager;

/** Signature create uploads with no transaction open, then saves in a short one; a failed save deletes the image. */
class SignatureServiceUploadOrderingTest {

    private static final String KEY = "signatures/s_1.png";

    private final List<String> events = new ArrayList<>();
    private final SignatureRepository repository = mock(SignatureRepository.class);
    private final FileStorageService storage = mock(FileStorageService.class);
    private final SignatureService service = new SignatureService(repository,
            Mappers.getMapper(SignatureMapper.class), storage, mock(AuditLogService.class));

    @BeforeEach
    void setUp() {
        service.setTransactionManager(new RecordingTransactionManager(events));
        SecurityContextHolder.getContext()
                .setAuthentication(new UsernamePasswordAuthenticationToken("alice", null, List.of()));
        when(storage.detectContentType(any(org.springframework.web.multipart.MultipartFile.class)))
                .thenCallRealMethod();
        when(storage.uploadFile(any(org.springframework.web.multipart.MultipartFile.class), anyString()))
                .thenAnswer(inv -> {
                    events.add("upload");
                    return new FileUploadResponse("s.png", KEY, null, "image/png", 10L, "ok");
                });
        when(repository.save(any())).thenAnswer(inv -> {
            events.add("save");
            Signature saved = inv.getArgument(0);
            saved.setId(UUID.randomUUID());
            return saved;
        });
        org.mockito.Mockito.doAnswer(inv -> {
            events.add("delete:" + inv.getArgument(0));
            return null;
        }).when(storage).deleteFile(anyString());
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private MockMultipartFile image() throws Exception {
        return new MockMultipartFile("file", "sig", "image/png", SignatureImageTestSupport.png(200, 80));
    }

    @Test
    void theImageIsUploadedBeforeTheTransactionBegins() throws Exception {
        service.create("sig", false, image());

        assertThat(events).containsExactly("upload", "begin", "save", "commit");
    }

    @Test
    void aFailedSaveDeletesTheUploadedImageAfterTheRollback() throws Exception {
        org.mockito.Mockito.doThrow(new IllegalStateException("db down")).when(repository).save(any());

        assertThatThrownBy(() -> service.create("sig", false, image())).isInstanceOf(IllegalStateException.class);

        assertThat(events).containsExactly("upload", "begin", "rollback", "delete:" + KEY);
    }
}
