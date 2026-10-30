package com.almanara.edms.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;

/**
 * A temporary directory created by this class and deleted only by it. There is no way to hand it an existing path, so
 * a delete can never reach a caller-supplied or pre-existing directory; the walk does not follow symbolic links, so it
 * cannot leave the tree either.
 */
public final class RunOwnedTempDirectory {

    private final Path root;

    private RunOwnedTempDirectory(Path root) {
        this.root = root;
    }

    /** A new, uniquely named directory under {@code java.io.tmpdir}. */
    public static RunOwnedTempDirectory create(String prefix) {
        try {
            return new RunOwnedTempDirectory(Files.createTempDirectory(prefix));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public Path path() {
        return root;
    }

    /** Deletes the tree at JVM exit, whether the tests passed or failed. */
    public RunOwnedTempDirectory deleteOnExit() {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try {
                delete();
            } catch (IOException e) {
                System.err.println("Could not delete test storage " + root + ": " + e);
            }
        }, "run-owned-temp-directory-cleanup"));
        return this;
    }

    /** Deletes this directory and everything in it; a link inside is removed, never followed. Idempotent. */
    public void delete() throws IOException {
        if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.delete(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path dir, IOException failure) throws IOException {
                if (failure != null) {
                    throw failure;
                }
                Files.delete(dir);
                return FileVisitResult.CONTINUE;
            }
        });
    }
}
