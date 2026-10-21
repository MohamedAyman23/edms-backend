package com.almanara.edms.document.selection;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import com.almanara.edms.document.engine.service.DataFetcherService;
import com.almanara.edms.document.engine.service.DocumentDataResolver;

import lombok.RequiredArgsConstructor;

/**
 * The strict check behind bulk generation (spec 011 AUTH-2/AUTH-3): the caller must hold the read authority of every
 * shipment-derived table the shipment actually contributes. Reports the authority names the caller is missing
 * (names only: no table, row, party or port data) so a caller can be told everything that is missing at once.
 * <p>
 * Fails closed: a contributed table with no registered read authority makes the check throw
 * {@link AccessDeniedException} (generic, naming no authority), whatever else the caller holds, as
 * {@link DocumentDataAccess} does.
 */
@Component
@RequiredArgsConstructor
public class ShipmentGenerationAccess {

    private final DocumentDataResolver dataResolver;
    private final DataFetcherService dataFetcherService;

    /**
     * The read authorities the caller lacks for the tables the shipment contributes: distinct, sorted, empty when the
     * caller holds them all.
     *
     * @throws AccessDeniedException when a contributed table has no registered read authority
     */
    public List<String> missingReadAuthorities(UUID shipmentId) {
        Set<String> missing = new TreeSet<>();
        for (String table : dataResolver.shipmentTableNames(shipmentId)) {
            String required = dataFetcherService.requiredReadAuthority(table);
            if (required == null || required.isBlank()) {
                throw new AccessDeniedException("A contributed table has no registered read authority");
            }
            if (!holds(required)) {
                missing.add(required);
            }
        }
        return List.copyOf(missing);
    }

    private static boolean holds(String authority) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.isAuthenticated()
                && auth.getAuthorities().stream().anyMatch(a -> authority.equals(a.getAuthority()));
    }
}
