package com.almanara.edms.document.template.dto;

public record RuntimeMapping(
        String defaultValue,   // optional — used when the user leaves this field blank at generation time
        String label           // optional — shown in the mapping/generation UI, never written into the token itself
) {}