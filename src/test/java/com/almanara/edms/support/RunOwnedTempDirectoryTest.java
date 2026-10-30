package com.almanara.edms.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RunOwnedTempDirectoryTest {

    @Test
    void createsAUniqueDirectoryUnderTheTempDirectoryAndDeletesOnlyItsOwnTree() throws IOException {
        RunOwnedTempDirectory first = RunOwnedTempDirectory.create("edms-owned-test");
        RunOwnedTempDirectory second = RunOwnedTempDirectory.create("edms-owned-test");
        try {
            assertThat(first.path()).isNotEqualTo(second.path());
            assertThat(first.path().getParent().toAbsolutePath().normalize())
                    .isEqualTo(Path.of(System.getProperty("java.io.tmpdir")).toAbsolutePath().normalize());
            Files.writeString(Files.createDirectories(first.path().resolve("generated/excel")).resolve("a.xlsx"), "x");

            first.delete();
            first.delete(); // idempotent

            assertThat(first.path()).doesNotExist();
            assertThat(second.path()).as("another run-owned directory is untouched").isDirectory();
        } finally {
            second.delete();
        }
    }

    @Test
    void aLinkInsideTheTreeIsRemovedButItsTargetIsNotFollowed(@TempDir Path outside) throws IOException {
        Path keep = Files.writeString(outside.resolve("keep.txt"), "must survive");
        RunOwnedTempDirectory owned = RunOwnedTempDirectory.create("edms-owned-link-test");
        Path link = owned.path().resolve("link");
        try {
            Files.createSymbolicLink(link, outside);
        } catch (IOException | UnsupportedOperationException e) {
            owned.delete();
            assumeTrue(false, "symbolic links are not available here: " + e);
        }

        owned.delete();

        assertThat(owned.path()).doesNotExist();
        assertThat(keep).hasContent("must survive");
    }
}
