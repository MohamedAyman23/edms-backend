package com.almanara.edms.document.type;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.almanara.edms.document.numbering.NumberingService;
import com.almanara.edms.document.numbering.entity.NumberingConfiguration;
import com.almanara.edms.document.template.repository.PublishedFormat;
import com.almanara.edms.document.template.repository.TemplateVersionRepository;
import com.almanara.edms.document.type.entity.DocumentType;

import lombok.RequiredArgsConstructor;

/**
 * Whether document types can be generated now (spec 011 DEF/SEL): the type is active, has a published template
 * version in some format, and has an active numbering configuration. Templates and numbering are read once for the
 * whole collection, not once per type. Callers decide how much of the result a given user may see.
 */
@Component
@RequiredArgsConstructor
public class DocumentTypeReadiness {

    public static final String REASON_TYPE_INACTIVE = "TYPE_INACTIVE";
    public static final String REASON_NO_TEMPLATE = "NO_TEMPLATE";
    public static final String REASON_NUMBERING_INACTIVE = "NUMBERING_INACTIVE";

    /** {@code reason} is null when ready; {@code publishedFormats} is sorted. */
    public record Readiness(boolean ready, String reason, List<String> publishedFormats) {
    }

    private final TemplateVersionRepository templateVersions;
    private final NumberingService numberingService;

    /** Readiness by type id; empty (and nothing read) for an empty collection. */
    public Map<UUID, Readiness> assess(Collection<DocumentType> types) {
        if (types.isEmpty()) {
            return Map.of();
        }
        List<UUID> ids = types.stream().map(DocumentType::getId).toList();
        Map<UUID, Set<String>> formats = templateVersions.findPublishedFormatsByDocumentTypeIds(ids).stream()
                .collect(Collectors.groupingBy(PublishedFormat::documentTypeId,
                        Collectors.mapping(PublishedFormat::format, Collectors.toCollection(TreeSet::new))));
        Map<UUID, NumberingConfiguration> numbering = numberingService.findActiveByDocumentTypeIds(ids);

        Map<UUID, Readiness> result = new HashMap<>();
        for (DocumentType type : types) {
            Set<String> typeFormats = formats.getOrDefault(type.getId(), Set.of());
            String reason = !type.isActive() ? REASON_TYPE_INACTIVE
                    : typeFormats.isEmpty() ? REASON_NO_TEMPLATE
                    : !numbering.containsKey(type.getId()) ? REASON_NUMBERING_INACTIVE
                    : null;
            result.put(type.getId(), new Readiness(reason == null, reason, List.copyOf(typeFormats)));
        }
        return result;
    }
}
