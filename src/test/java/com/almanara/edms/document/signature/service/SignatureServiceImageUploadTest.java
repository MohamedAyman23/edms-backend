package com.almanara.edms.document.signature.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.document.signature.mapper.SignatureMapper;
import com.almanara.edms.document.signature.repository.SignatureRepository;
import com.almanara.edms.file.dto.FileUploadResponse;
import com.almanara.edms.file.service.FileStorageService;

/** E8c: uploads are checked by content, not by the declared type alone, and nothing is stored when they fail. */
class SignatureServiceImageUploadTest {

    private final SignatureRepository repository = mock(SignatureRepository.class);
    private final FileStorageService storage = mock(FileStorageService.class);
    private final SignatureService service = new SignatureService(repository,
            Mappers.getMapper(SignatureMapper.class), storage, mock(AuditLogService.class));

    @BeforeEach
    void setUp() {
        SecurityContextHolder.getContext()
                .setAuthentication(new UsernamePasswordAuthenticationToken("alice", null, List.of()));
        // The detection is the store's shared default rule; the mock must run it, not return null.
        when(storage.detectContentType(any(org.springframework.web.multipart.MultipartFile.class)))
                .thenCallRealMethod();
        when(storage.uploadFile(any(org.springframework.web.multipart.MultipartFile.class), anyString()))
                .thenReturn(new FileUploadResponse("s.png", "signatures/s.png", null, "image/png", 10L, "ok"));
        when(repository.save(any())).thenAnswer(inv -> {
            com.almanara.edms.document.signature.entity.Signature saved = inv.getArgument(0);
            saved.setId(java.util.UUID.randomUUID());
            return saved;
        });
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private MockMultipartFile file(byte[] content, String declared) {
        return new MockMultipartFile("file", "sig", declared, content);
    }

    @Test
    void aValidPngAndAValidJpegAreStored() throws Exception {
        assertThat(service.create("png", false, file(SignatureImageTestSupport.png(200, 80), "image/png"))).isNotNull();
        assertThat(service.create("jpg", false, file(SignatureImageTestSupport.jpeg(200, 80), "image/jpeg")))
                .isNotNull();

        verify(storage, org.mockito.Mockito.times(2)).uploadFile(any(org.springframework.web.multipart.MultipartFile.class),
                anyString());
    }

    @Test
    void aPngDeclaring60000By60000IsRejectedAndNothingIsStored() {
        assertRejected(file(SignatureImageTestSupport.declaredPng(60000, 60000), "image/png"), "dimensions");
    }

    @Test
    void textSvgAndHtmlLabelledAsImagesAreRejectedAndNothingIsStored() {
        for (String declared : new String[] { "image/png", "image/jpeg" }) {
            assertRejected(file("plain text".getBytes(StandardCharsets.UTF_8), declared), "PNG or JPEG");
            assertRejected(file("<svg xmlns=\"http://www.w3.org/2000/svg\"/>".getBytes(StandardCharsets.UTF_8), declared),
                    "PNG or JPEG");
            assertRejected(file("<html><script>1</script></html>".getBytes(StandardCharsets.UTF_8), declared),
                    "PNG or JPEG");
        }
    }

    @Test
    void aPngLabelledAsJpegIsRejectedAndNothingIsStored() throws Exception {
        assertRejected(file(SignatureImageTestSupport.png(20, 20), "image/jpeg"), "PNG or JPEG");
    }

    @Test
    void aPdfIsRejectedWhateverItDeclaresAndNothingIsStored() {
        byte[] pdf = "%PDF-1.4\n%fake".getBytes(StandardCharsets.UTF_8);
        for (String declared : new String[] { "application/pdf", "image/png", "image/jpeg" }) {
            assertRejected(file(pdf, declared), "PNG or JPEG");
        }
    }

    @Test
    void theExistingDeclaredTypeRuleStillApplies() throws Exception {
        assertThatThrownBy(() -> service.create("x", false, file(SignatureImageTestSupport.png(20, 20), "image/gif")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("PNG or JPEG");
        verify(storage, never()).uploadFile(any(org.springframework.web.multipart.MultipartFile.class), anyString());
    }

    private void assertRejected(MockMultipartFile file, String messagePart) {
        assertThatThrownBy(() -> service.create("sig", false, file)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(messagePart);
        verify(storage, never()).uploadFile(any(org.springframework.web.multipart.MultipartFile.class), anyString());
        verify(repository, never()).save(any());
    }
}
