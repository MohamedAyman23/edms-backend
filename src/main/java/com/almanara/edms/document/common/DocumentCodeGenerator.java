package com.almanara.edms.document.common;

import com.almanara.edms.common.service.SequenceNumberService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

@Component
@RequiredArgsConstructor
public class DocumentCodeGenerator {

    private final SequenceNumberService sequenceNumberService;

    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyyMMdd");

    /**
     * Generates a code in the format: {prefix}-{date}-{sequence padded to 3 digits}
     * Example: DT-20260818-001
     */
    public String generateCode(String prefix) {
        String dateStr = LocalDate.now().format(DATE_FORMATTER);
        long seq = sequenceNumberService.getNextSequence(prefix.toLowerCase());
        return prefix + "-" + dateStr + "-" + String.format("%03d", seq);
    }
}