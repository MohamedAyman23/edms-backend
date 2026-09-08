package com.almanara.edms.document.engine.service;

import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;

@Slf4j
@Service
public class PdfGeneratorService {

    /**
     * Generates a PDF from the given HTML content.
     * @param htmlContent The HTML content to convert to PDF.
     * @return The generated PDF as a byte array.
     * @throws RuntimeException If the PDF generation fails.
     * @throws IllegalArgumentException If the input parameter is null or invalid.
     */
    public byte[] generatePdf(String htmlContent) {
        try (ByteArrayOutputStream outputStream = new ByteArrayOutputStream()) {
            PdfRendererBuilder builder = new PdfRendererBuilder();
            builder.useFastMode();
            builder.withHtmlContent(htmlContent, null);
            builder.toStream(outputStream);
            builder.run();
            return outputStream.toByteArray();
        } catch (Exception e) {
            log.error("PDF generation failed", e);
            throw new RuntimeException("Failed to generate PDF: " + e.getMessage());
        }
    }
}