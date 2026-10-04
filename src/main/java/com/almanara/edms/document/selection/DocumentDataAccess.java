package com.almanara.edms.document.selection;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import com.almanara.edms.document.engine.service.DataFetcherService;
import com.almanara.edms.document.selection.entity.DocumentSelection;

import lombok.RequiredArgsConstructor;

/**
 * Who may read the data behind a document: selecting rows of a table, and reading what was generated from them, need
 * the same entity-level READ authority as reading that entity through its own API (e.g. EMPLOYEE_READ for
 * employees), for the selected table and for every related table its relation fields read. Fails closed: a table
 * that is not registered, or has no read authority, cannot be read.
 * <p>
 * A generated file is derived from its document's selections, which cannot change while the file exists (changing
 * them clears it), so the selections are what reading the file requires.
 */
@Component
@RequiredArgsConstructor
public class DocumentDataAccess {

    private final DataFetcherService dataFetcherService;
    private final DocumentSelectionRepository selectionRepository;

    /** @throws AccessDeniedException unless the caller holds the read authority of {@code tableName} */
    public void requireTableReadable(String tableName) {
        String required = dataFetcherService.requiredReadAuthority(tableName);
        if (required == null || !holds(required)) {
            throw new AccessDeniedException("Missing authority " + required + " for table " + tableName);
        }
    }

    /**
     * Requires the read authority of every related table the relation fields of a selection read
     * ({@code items.productName}: the child table of {@code items}).
     *
     * @throws AccessDeniedException    when one is missing
     * @throws IllegalArgumentException when a relation field is invalid
     */
    public void requireRelationsReadable(String tableName, List<String> fieldNames) {
        for (String relatedTable : dataFetcherService.relationTables(tableName, fieldNames)) {
            requireTableReadable(relatedTable);
        }
    }

    /** True when the caller may read all a selection reads: its table and every related table. */
    public boolean canRead(DocumentSelection selection) {
        try {
            requireTableReadable(selection.getTableName());
            requireRelationsReadable(selection.getTableName(), selection.getFieldNames());
            return true;
        } catch (AccessDeniedException | IllegalArgumentException e) {
            return false; // an invalid stored selection cannot be read either
        }
    }

    /** @throws AccessDeniedException unless the caller may read all the selection reads */
    public void requireSelectionReadable(DocumentSelection selection) {
        if (!canRead(selection)) {
            throw new AccessDeniedException("Not authorized to read selection " + selection.getId());
        }
    }

    /**
     * Requires reading every selection of a document, i.e. everything its generated content is derived from. A
     * document without selections derives nothing from table data and needs nothing here.
     *
     * @throws AccessDeniedException when any selection cannot be read
     */
    public void requireDocumentDataReadable(UUID documentId) {
        for (DocumentSelection selection : selectionRepository.findByGeneratedDocumentId(documentId)) {
            if (!canRead(selection)) {
                throw new AccessDeniedException("Not authorized to read the data of document " + documentId);
            }
        }
    }

    /** The registered tables whose read authority the caller holds. */
    public Set<String> readableTables() {
        return dataFetcherService.getRegisteredTables().stream()
                .filter(table -> {
                    String required = dataFetcherService.requiredReadAuthority(table);
                    return required != null && holds(required);
                })
                .collect(Collectors.toSet());
    }

    private static boolean holds(String authority) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.isAuthenticated()
                && auth.getAuthorities().stream().anyMatch(a -> authority.equals(a.getAuthority()));
    }
}
