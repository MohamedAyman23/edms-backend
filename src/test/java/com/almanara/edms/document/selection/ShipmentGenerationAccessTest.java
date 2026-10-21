package com.almanara.edms.document.selection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import com.almanara.edms.document.engine.service.DataFetcherService;
import com.almanara.edms.document.engine.service.DocumentDataResolver;

/**
 * Spec 011 AUTH-2/AUTH-3 (T011): the strict check behind bulk generation and the selection readiness block. It reports
 * the read-authority names the caller is missing for exactly the tables the shipment contributes, and names only.
 * Reporting is a list, so callers can show every missing authority at once. The one exception is a contributed table
 * with no registered read authority: the check fails closed with an {@code AccessDeniedException} that names no
 * authority (as {@code DocumentDataAccess} does), whatever else the caller holds.
 */
class ShipmentGenerationAccessTest {

    private final DocumentDataResolver resolver = mock(DocumentDataResolver.class);
    private final DataFetcherService fetcher = mock(DataFetcherService.class);
    private final ShipmentGenerationAccess access = new ShipmentGenerationAccess(resolver, fetcher);

    private final UUID shipmentId = UUID.randomUUID();

    @BeforeEach
    void authorities() {
        when(fetcher.requiredReadAuthority("shipments")).thenReturn("SHIPMENT_READ");
        when(fetcher.requiredReadAuthority("containers")).thenReturn("SHIPMENT_READ");
        when(fetcher.requiredReadAuthority("customers")).thenReturn("CUSTOMER_READ");
        when(fetcher.requiredReadAuthority("consignees")).thenReturn("CONSIGNEE_READ");
        when(fetcher.requiredReadAuthority("loading_ports")).thenReturn("PORT_READ");
        when(fetcher.requiredReadAuthority("discharge_ports")).thenReturn("PORT_READ");
        when(fetcher.requiredReadAuthority("companies")).thenReturn("COMPANY_READ");
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    private void caller(String... authorities) {
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                "caller", null, java.util.Arrays.stream(authorities).map(SimpleGrantedAuthority::new).toList()));
    }

    @Test
    void reportsEveryMissingAuthorityOfTheContributedTables() {
        when(resolver.shipmentTableNames(shipmentId)).thenReturn(List.of("shipments", "containers", "customers",
                "consignees", "companies"));
        caller("SHIPMENT_READ", "CONSIGNEE_READ");

        assertThat(access.missingReadAuthorities(shipmentId)).containsExactly("COMPANY_READ", "CUSTOMER_READ");
    }

    @Test
    void reportsNothingForACallerHoldingThemAll() {
        when(resolver.shipmentTableNames(shipmentId)).thenReturn(List.of("shipments", "customers", "loading_ports"));
        caller("SHIPMENT_READ", "CUSTOMER_READ", "PORT_READ", "DOCUMENT_GENERATE");

        assertThat(access.missingReadAuthorities(shipmentId)).isEmpty();
    }

    @Test
    void doesNotAskAboutTablesTheShipmentDoesNotContribute() {
        when(resolver.shipmentTableNames(shipmentId)).thenReturn(List.of("shipments", "customers"));
        caller("SHIPMENT_READ");

        assertThat(access.missingReadAuthorities(shipmentId)).containsExactly("CUSTOMER_READ");
        verify(fetcher, never()).requiredReadAuthority("consignees");
        verify(fetcher, never()).requiredReadAuthority("loading_ports");
        verify(fetcher, never()).requiredReadAuthority("companies");
    }

    @Test
    void anAuthoritySharedByTwoTablesIsReportedOnceInAlphabeticalOrder() {
        when(resolver.shipmentTableNames(shipmentId)).thenReturn(List.of("discharge_ports", "loading_ports",
                "customers"));
        caller();

        assertThat(access.missingReadAuthorities(shipmentId)).containsExactly("CUSTOMER_READ", "PORT_READ");
    }

    @Test
    void aShipmentThatContributesNothingBeyondItselfNeedsOnlyShipmentRead() {
        when(resolver.shipmentTableNames(shipmentId)).thenReturn(List.of("shipments"));
        caller("DOCUMENT_GENERATE");

        assertThat(access.missingReadAuthorities(shipmentId)).containsExactly("SHIPMENT_READ");
    }

    @Test
    void withoutAnAuthenticatedCallerEverythingIsMissing() {
        when(resolver.shipmentTableNames(shipmentId)).thenReturn(List.of("shipments", "customers"));
        SecurityContextHolder.clearContext();

        assertThat(access.missingReadAuthorities(shipmentId)).containsExactly("CUSTOMER_READ", "SHIPMENT_READ");
    }

    @Test
    void returnsAuthorityNamesOnlyAndReadsNoRows() {
        when(resolver.shipmentTableNames(shipmentId)).thenReturn(List.of("shipments", "customers"));
        caller("SHIPMENT_READ");

        List<String> missing = access.missingReadAuthorities(shipmentId);

        assertThat(missing).allMatch(name -> name.matches("[A-Z_]+_READ"));
        // the only things consulted are the table names and the authority a table requires: no rows, no parties
        verify(resolver).shipmentTableNames(shipmentId);
        verify(fetcher, never()).fetchData(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any());
        verify(fetcher, never()).fetchWithRelations(anyString(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void failsClosedWhenAContributedTableHasNoRegisteredReadAuthority() {
        when(resolver.shipmentTableNames(shipmentId)).thenReturn(List.of("shipments", "unregistered_table"));
        when(fetcher.requiredReadAuthority("unregistered_table")).thenReturn(null);
        caller("SHIPMENT_READ", "CUSTOMER_READ", "PORT_READ");

        assertThatThrownBy(() -> access.missingReadAuthorities(shipmentId))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void failsClosedEvenWhenOtherAuthoritiesAreAlsoMissingAndEvenForAnAdministratorLikeCaller() {
        when(resolver.shipmentTableNames(shipmentId)).thenReturn(List.of("customers", "unregistered_table"));
        when(fetcher.requiredReadAuthority("unregistered_table")).thenReturn(null);
        caller();
        assertThatThrownBy(() -> access.missingReadAuthorities(shipmentId))
                .isInstanceOf(AccessDeniedException.class);

        caller("SHIPMENT_READ", "CUSTOMER_READ", "CONSIGNEE_READ", "PORT_READ", "COMPANY_READ");
        assertThatThrownBy(() -> access.missingReadAuthorities(shipmentId))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void theFailClosedMessageNamesNoAuthority() {
        when(resolver.shipmentTableNames(shipmentId)).thenReturn(List.of("unregistered_table"));
        when(fetcher.requiredReadAuthority("unregistered_table")).thenReturn(null);
        caller();

        assertThatThrownBy(() -> access.missingReadAuthorities(shipmentId))
                .isInstanceOf(AccessDeniedException.class)
                .message().doesNotContain("_READ");
    }

    @Test
    void aBlankAuthorityIsTreatedAsUnregisteredToo() {
        when(resolver.shipmentTableNames(shipmentId)).thenReturn(List.of("customers", "weird_table"));
        when(fetcher.requiredReadAuthority("weird_table")).thenReturn("  ");
        caller("CUSTOMER_READ");

        assertThatThrownBy(() -> access.missingReadAuthorities(shipmentId))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void theStrictCheckIsAPublicNameOnlyApi() throws NoSuchMethodException {
        Method m = ShipmentGenerationAccess.class.getMethod("missingReadAuthorities", UUID.class);

        assertThat(m.getReturnType()).isEqualTo(List.class);
        assertThat(((java.lang.reflect.ParameterizedType) m.getGenericReturnType()).getActualTypeArguments())
                .containsExactly(String.class);
    }
}
