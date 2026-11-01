package com.almanara.edms.file.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.util.unit.DataSize;
import org.springframework.web.multipart.MultipartFile;

/**
 * L3: the local store's key-based upload applies the R2 rules (empty, size, content type, name, key) before writing,
 * and a caller-supplied key can never write outside the configured root.
 */
class LocalFileStorageServiceTest {

    private static final String PDF = "application/pdf";

    /** Content with a real PDF header (uploads are checked by magic bytes), within the 16-byte test limit. */
    private static final String PDF_BYTES = "%PDF-1.4";

    @TempDir
    Path base;

    private LocalFileStorageService store() throws IOException {
        Path root = Files.createDirectories(base.resolve("root"));
        return new LocalFileStorageService(root.toString(), DataSize.ofBytes(16));
    }

    private static MultipartFile file(String name, String contentType, String content) {
        return new MockMultipartFile("file", name, contentType, content.getBytes(StandardCharsets.UTF_8));
    }

    private long filesUnder(Path dir) throws IOException {
        try (var walk = Files.walk(dir)) {
            return walk.filter(Files::isRegularFile).count();
        }
    }

    @Test
    void theKeyBasedUploadRefusesWhatR2RefusesAndWritesNothing() throws IOException {
        LocalFileStorageService store = store();
        String key = store.newStorageKey("shipments/gov-files/s/pdf", "a.pdf");

        assertThatThrownBy(() -> store.uploadFileToKey(file("a.pdf", PDF, ""), key)).hasMessageContaining("empty");
        assertThatThrownBy(() -> store.uploadFileToKey(file("a.pdf", PDF, "x".repeat(17)), key))
                .hasMessageContaining("exceeds maximum");
        assertThatThrownBy(() -> store.uploadFileToKey(file("a.html", "text/html", "<p>"), key))
                .hasMessageContaining("File type not allowed");
        assertThatThrownBy(() -> store.uploadFileToKey(file(" ", PDF, PDF_BYTES), key)).hasMessageContaining("File name");
        assertThatThrownBy(() -> store.uploadFileToKey(file("a.pdf", PDF, PDF_BYTES), " "))
                .hasMessageContaining("Storage key");
        assertThat(filesUnder(base)).isZero();

        assertThat(store.uploadFileToKey(file("a.pdf", PDF, PDF_BYTES), key).storageKey()).isEqualTo(key);
        assertThat(store.fileExists(key)).isTrue();
    }

    @Test
    void aKeyCannotEscapeTheRoot() throws IOException {
        LocalFileStorageService store = store();
        for (String key : new String[] { "../outside.pdf", "a/../../outside.pdf", "..", ".",
                base.resolve("outside.pdf").toAbsolutePath().toString() }) {
            assertThatThrownBy(() -> store.uploadFileToKey(file("a.pdf", PDF, PDF_BYTES), key)).as(key)
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(filesUnder(base)).isZero();
        assertThatThrownBy(() -> store.deleteFile("../outside.pdf")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void validateUploadMatchesTheWriteAndDeleteIsIdempotent() throws IOException {
        LocalFileStorageService store = store();
        assertThatThrownBy(() -> store.validateUpload(file("a.html", "text/html", "<p>")))
                .hasMessageContaining("File type not allowed");
        store.validateUpload(file("a.pdf", PDF, PDF_BYTES));
        assertThat(store.maxCallDuration()).isEqualTo(Duration.ZERO);

        String key = store.newStorageKey("p", "a.pdf");
        store.uploadFileToKey(file("a.pdf", PDF, PDF_BYTES), key);
        store.deleteFile(key);
        store.deleteFile(key);
        assertThat(store.fileExists(key)).isFalse();
    }
}
