package com.almanara.edms.file.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** listKeys on the local store: prefix match, strictly-older filter, '/' separated keys. */
class LocalFileStorageListKeysTest {

    @TempDir
    Path root;

    @Test
    void listsOnlyOldFilesUnderThePrefixWithSlashSeparatedKeys() throws Exception {
        LocalFileStorageService store = new LocalFileStorageService(root.toString());
        store.uploadFileWithKey(new byte[] { 1 }, "signatures/old.png", "image/png");
        store.uploadFileWithKey(new byte[] { 1 }, "signatures/young.png", "image/png");
        store.uploadFileWithKey(new byte[] { 1 }, "generated/pdf/old.pdf", "application/pdf");
        Files.setLastModifiedTime(root.resolve("signatures/old.png"), FileTime.from(Instant.now().minusSeconds(7200)));
        Files.setLastModifiedTime(root.resolve("generated/pdf/old.pdf"), FileTime.from(Instant.now().minusSeconds(7200)));

        assertThat(store.listKeys("signatures/", Instant.now().minusSeconds(3600))).containsExactly("signatures/old.png");
        assertThat(store.listKeys("generated/", Instant.now().minusSeconds(3600)))
                .containsExactly("generated/pdf/old.pdf");
    }

    @Test
    void anEmptyStoreHasNoKeys() {
        assertThat(new LocalFileStorageService(root.resolve("missing").toString()).listKeys("signatures/", Instant.now()))
                .isEmpty();
    }
}
