package com.almanara.edms.document.template.repository;

import java.util.UUID;

/** A document type and one format it has a published template version in. */
public record PublishedFormat(UUID documentTypeId, String format) {
}
