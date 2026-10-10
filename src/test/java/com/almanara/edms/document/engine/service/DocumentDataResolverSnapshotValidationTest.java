package com.almanara.edms.document.engine.service;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.almanara.edms.company.CompanyRepository;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.selection.DocumentSelectionRepository;
import com.almanara.edms.shipment.repository.ShipmentRepository;

/** BR-005 / spec 009 FR-012: a replacement snapshot holds registered tables only (real table registry). */
class DocumentDataResolverSnapshotValidationTest {

    private final DocumentDataResolver resolver = new DocumentDataResolver(mock(DocumentSelectionRepository.class),
            mock(ShipmentRepository.class), new DataFetcherService(), mock(CompanyRepository.class));

    @Test
    void registeredTablesWithRowsAreAccepted() {
        assertThatCode(() -> resolver.requireRegisteredTables(List.of(
                new TableData("shipments", List.of(Map.of("vessel", "X"))),
                new TableData("containers", List.of()),
                new TableData("Employees", List.of())))).doesNotThrowAnyException();
        assertThatCode(() -> resolver.requireRegisteredTables(List.of())).doesNotThrowAnyException();
    }

    @Test
    void anUnknownTableIsRejected() {
        assertThatThrownBy(() -> resolver.requireRegisteredTables(List.of(new TableData("no_such_table", List.of()))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("no_such_table");
    }

    @Test
    void aMissingSnapshotIsRejected() {
        assertThatThrownBy(() -> resolver.requireRegisteredTables(null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aBlankNullOrAbsentTableIsRejected() {
        assertThatThrownBy(() -> resolver.requireRegisteredTables(List.of(new TableData(" ", List.of()))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> resolver.requireRegisteredTables(List.of(new TableData(null, List.of()))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> resolver.requireRegisteredTables(Arrays.asList((TableData) null)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aTableWithoutARowsListIsRejected() {
        assertThatThrownBy(() -> resolver.requireRegisteredTables(List.of(new TableData("shipments", null))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("shipments");
    }
}
