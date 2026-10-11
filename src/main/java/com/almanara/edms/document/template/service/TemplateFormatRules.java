package com.almanara.edms.document.template.service;

import java.util.Locale;
import java.util.Set;

import com.almanara.edms.common.exception.BadRequestException;
import com.almanara.edms.document.template.entity.TemplateVersion.SourceType;

/**
 * BR-030(b): the creation-time rules for a template's output {@code format} and a version's {@code sourceType}, shared
 * by every path that creates one. They mirror what generation accepts ({@code DocumentEngineService}): an EXCEL
 * template needs an uploaded Excel source, a WORD template an uploaded Word source, a PDF template either (PDF is
 * derived); DESIGNER and UPLOADED_PDF sources are never generated, so they are refused up front. Messages are written
 * for the client (BR-008) and echo no client input.
 */
public final class TemplateFormatRules {

    static final Set<String> FORMATS = Set.of("PDF", "EXCEL", "WORD");

    private TemplateFormatRules() {
    }

    /** @return the format in upper case; a blank or unknown format is a 400 */
    public static String normalizeFormat(String format) {
        if (format == null || format.isBlank()) {
            throw new BadRequestException("Format is required (PDF, EXCEL or WORD).");
        }
        String normalized = format.toUpperCase(Locale.ROOT);
        if (!FORMATS.contains(normalized)) {
            throw new BadRequestException("Unsupported template format. Allowed: PDF, EXCEL, WORD.");
        }
        return normalized;
    }

    /**
     * Checks that a version with {@code sourceType} may be created for a template of {@code format}.
     *
     * @param format an already normalized format (see {@link #normalizeFormat})
     */
    public static void requireSourceType(String format, SourceType sourceType) {
        if (sourceType == null) {
            throw new BadRequestException("Source type is required.");
        }
        if (sourceType != SourceType.UPLOADED_EXCEL && sourceType != SourceType.UPLOADED_WORD) {
            throw new BadRequestException("Source type " + sourceType
                    + " is not supported for new templates. Use UPLOADED_EXCEL or UPLOADED_WORD.");
        }
        if ("EXCEL".equals(format) && sourceType != SourceType.UPLOADED_EXCEL) {
            throw new BadRequestException("An EXCEL template requires an UPLOADED_EXCEL source.");
        }
        if ("WORD".equals(format) && sourceType != SourceType.UPLOADED_WORD) {
            throw new BadRequestException("A WORD template requires an UPLOADED_WORD source.");
        }
    }
}
