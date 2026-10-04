package com.almanara.edms.document.engine.service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import lombok.extern.slf4j.Slf4j;

/**
 * Converts Excel / Word files to PDF using a headless LibreOffice binary.
 *
 * Why LibreOffice: it's the only realistic way to get faithful styling
 * (merged cells, fonts, borders, embedded images, page setup) without a
 * commercial library. POI + PDFBox can't reproduce Excel layout at all —
 * it would just render text.
 *
 * Requires the container to have `soffice` on PATH (or override
 * app.libreoffice.binary). Alpine/Debian package: libreoffice-calc +
 * libreoffice-writer + fontconfig + a font family (fonts-dejavu).
 */
@Slf4j
@Service
public class DocumentConversionService {

    @Value("${app.libreoffice.binary:soffice}")
    private String libreOfficeBinary;

    @Value("${app.libreoffice.timeout-seconds:120}")
    private long timeoutSeconds;

    /**
     * Converts an Excel or Word file to PDF.
     *
     * @param source          the rendered bytes
     * @param sourceExtension "xlsx", "xlsm", "xltx", "xltm", "docx"
     * @return PDF bytes
     */
    public byte[] toPdf(byte[] source, String sourceExtension) {
        if (source == null || source.length == 0) {
            throw new IllegalArgumentException("Source document is empty.");
        }
        String ext = normalizeExtension(sourceExtension);

        Path workDir = null;
        try {
            workDir = Files.createTempDirectory("edms-convert-");
            Path inputFile = workDir.resolve("input." + ext);
            // LibreOffice follows external image relationships (http:// and file://): convert a copy without them.
            Files.write(inputFile, ExternalResourceStripper.strip(source));

            List<String> cmd = List.of(
                    libreOfficeBinary,
                    // Own profile per conversion: concurrent soffice processes
                    // sharing one user profile block or fail on its lock.
                    "-env:UserInstallation=" + workDir.resolve("profile").toUri(),
                    "--headless",
                    "--norestore",
                    "--nologo",
                    "--nofirststartwizard",
                    "--convert-to", "pdf",
                    "--outdir", workDir.toString(),
                    inputFile.toString());

            log.debug("Running LibreOffice: {}", String.join(" ", cmd));

            Path logFile = workDir.resolve("soffice.log");
            int exit = run(cmd, logFile, Duration.ofSeconds(timeoutSeconds));
            if (exit != 0) {
                throw new IllegalStateException(
                        "LibreOffice conversion failed (exit " + exit + "): " + readLog(logFile));
            }

            Path pdfFile = workDir.resolve("input.pdf");
            if (!Files.exists(pdfFile)) {
                throw new IllegalStateException(
                        "LibreOffice produced no PDF. Output: " + readLog(logFile));
            }

            byte[] pdf = Files.readAllBytes(pdfFile);
            log.info("Converted {} -> PDF ({} bytes)", ext, pdf.length);
            return pdf;

        } catch (IOException e) {
            throw new IllegalStateException("PDF conversion failed: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("PDF conversion interrupted", e);
        } finally {
            cleanup(workDir);
        }
    }

    /**
     * Runs {@code cmd} with its combined stdout/stderr written to
     * {@code logFile} — never read through a pipe, so a chatty or hung
     * process can't block this thread before the timeout is enforced.
     * On timeout the whole process tree is killed (the soffice launcher
     * spawns soffice.bin as a child).
     *
     * @return the process exit code
     * @throws IllegalStateException if the process doesn't finish within {@code timeout}
     */
    int run(List<String> cmd, Path logFile, Duration timeout) throws IOException, InterruptedException {
        Process process = new ProcessBuilder(cmd)
                .redirectErrorStream(true)
                .redirectOutput(logFile.toFile())
                .start();

        if (!process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
            process.descendants().forEach(ProcessHandle::destroyForcibly);
            process.destroyForcibly();
            // give the OS a moment to release the profile/lock files before cleanup
            process.waitFor(KILL_GRACE.toMillis(), TimeUnit.MILLISECONDS);
            throw new IllegalStateException(
                    "LibreOffice conversion timed out after " + timeout.toSeconds() + "s");
        }
        return process.exitValue();
    }

    private static final Duration KILL_GRACE = Duration.ofSeconds(5);
    private static final int MAX_LOG_CHARS = 4000;

    /** Tail of the process log for error messages; never throws. */
    private String readLog(Path logFile) {
        try {
            String output = Files.readString(logFile, StandardCharsets.UTF_8);
            return output.length() > MAX_LOG_CHARS
                    ? output.substring(output.length() - MAX_LOG_CHARS)
                    : output;
        } catch (IOException | UncheckedIOException e) {
            return "<process output unavailable: " + e.getMessage() + ">";
        }
    }

    private String normalizeExtension(String ext) {
        if (ext == null || ext.isBlank()) {
            return "xlsx";
        }
        return ext.startsWith(".") ? ext.substring(1).toLowerCase() : ext.toLowerCase();
    }

    /**
     * Best-effort cleanup of the per-request temp directory. Never throws —
     * a failure to delete a temp file is logged and ignored, since the
     * caller's only other option would be to mask the real conversion result
     * (or lack thereof) with a cleanup error.
     */
    void cleanup(Path dir) {
        if (dir == null) {
            return;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException e) {
                    log.warn("Failed to delete temporary file '{}': {}", p, e.getMessage());
                }
            });
        } catch (IOException | UncheckedIOException e) {
            log.warn("Failed to walk temporary directory '{}': {}", dir, e.getMessage());
        }
    }
}