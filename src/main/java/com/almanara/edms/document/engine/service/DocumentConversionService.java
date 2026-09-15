package com.almanara.edms.document.engine.service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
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
            Files.write(inputFile, source);

            List<String> cmd = List.of(
                    libreOfficeBinary,
                    "--headless",
                    "--norestore",
                    "--nologo",
                    "--nofirststartwizard",
                    "--convert-to", "pdf",
                    "--outdir", workDir.toString(),
                    inputFile.toString());

            log.debug("Running LibreOffice: {}", String.join(" ", cmd));

            Process process = new ProcessBuilder(cmd)
                    .redirectErrorStream(true)
                    .start();

            String output = new String(process.getInputStream().readAllBytes());

            boolean finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                throw new IllegalStateException(
                        "LibreOffice conversion timed out after " + timeoutSeconds + "s");
            }

            int exit = process.exitValue();
            if (exit != 0) {
                throw new IllegalStateException(
                        "LibreOffice conversion failed (exit " + exit + "): " + output);
            }

            Path pdfFile = workDir.resolve("input.pdf");
            if (!Files.exists(pdfFile)) {
                throw new IllegalStateException(
                        "LibreOffice produced no PDF. Output: " + output);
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
    private void cleanup(Path dir) {
        if (dir == null) {
            return;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException e) {
                    log.warn("Failed to delete temporary file '{}': {}", p, e.getMessage());
                    throw new IllegalStateException("Failed to clean up temporary file: " + e.getMessage(), e);
                }
            });
        } catch (IOException e) {
            log.warn("Failed to walk temporary directory '{}': {}", dir, e.getMessage());
            throw new IllegalStateException("Failed to clean up temporary directory: " + e.getMessage(), e);
        }
    }
}