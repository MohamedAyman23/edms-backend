package com.almanara.edms.document.numbering;

import com.almanara.edms.document.numbering.dto.GeneratedNumberResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/numbering")
@RequiredArgsConstructor
public class NumberingController {

    private final NumberingService numberingService;

    @PostMapping("/generate/{documentTypeCode}")
    @PreAuthorize("hasAuthority('DOCUMENT_GENERATE')")
    public ResponseEntity<GeneratedNumberResponse> generateNumber(@PathVariable String documentTypeCode) {
        String number = numberingService.generateNextNumber(documentTypeCode);
        return ResponseEntity.ok(new GeneratedNumberResponse(number));
    }
}