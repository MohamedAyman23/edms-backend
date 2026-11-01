package com.almanara.edms.shipment.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import com.almanara.edms.common.exception.BadRequestException;
import com.almanara.edms.common.exception.InvalidStateTransitionException;
import com.almanara.edms.shipment.enums.ShipmentStatus;

import static com.almanara.edms.shipment.enums.ShipmentStatus.*;

class ShipmentStatusPolicyTest {

    private static final Set<ShipmentStatus> LIFECYCLE = EnumSet.of(PLANNED, CONFIRMED, IN_TRANSIT, ARRIVED,
            DELIVERED, CANCELLED);

    private static final Map<ShipmentStatus, Set<ShipmentStatus>> ALLOWED = Map.of(
            PLANNED, EnumSet.of(CONFIRMED, CANCELLED),
            CONFIRMED, EnumSet.of(IN_TRANSIT, CANCELLED),
            IN_TRANSIT, EnumSet.of(ARRIVED, CANCELLED),
            ARRIVED, EnumSet.of(DELIVERED, CANCELLED),
            DELIVERED, EnumSet.noneOf(ShipmentStatus.class),
            CANCELLED, EnumSet.noneOf(ShipmentStatus.class));

    @Test
    void lifecycleStatusesAreExactlyTheSixV1Values() {
        for (ShipmentStatus status : ShipmentStatus.values()) {
            assertThat(ShipmentStatusPolicy.isLifecycleStatus(status)).isEqualTo(LIFECYCLE.contains(status));
        }
        assertThat(ShipmentStatusPolicy.initialStatus()).isEqualTo(PLANNED);
    }

    @Test
    void fullTransitionMatrixOverLifecycleStatuses() {
        for (ShipmentStatus from : LIFECYCLE) {
            for (ShipmentStatus to : LIFECYCLE) {
                if (from == to || ALLOWED.get(from).contains(to)) {
                    assertThatCode(() -> ShipmentStatusPolicy.assertTransition(from, to))
                            .as(from + " -> " + to).doesNotThrowAnyException();
                } else {
                    assertThatThrownBy(() -> ShipmentStatusPolicy.assertTransition(from, to))
                            .as(from + " -> " + to).isInstanceOf(InvalidStateTransitionException.class);
                }
            }
        }
    }

    @Test
    void nonLifecycleTargetsAreRejectedAsBadRequestFromEveryStatus() {
        for (ShipmentStatus from : ShipmentStatus.values()) {
            for (ShipmentStatus to : ShipmentStatus.values()) {
                if (!LIFECYCLE.contains(to)) {
                    assertThatThrownBy(() -> ShipmentStatusPolicy.assertTransition(from, to))
                            .as(from + " -> " + to).isInstanceOf(BadRequestException.class);
                }
            }
        }
    }

    @Test
    void legacyStatusCanOnlyMoveToCancelled() {
        for (ShipmentStatus legacy : ShipmentStatus.values()) {
            if (LIFECYCLE.contains(legacy)) {
                continue;
            }
            assertThatCode(() -> ShipmentStatusPolicy.assertTransition(legacy, CANCELLED)).doesNotThrowAnyException();
            for (ShipmentStatus to : LIFECYCLE) {
                if (to != CANCELLED) {
                    assertThatThrownBy(() -> ShipmentStatusPolicy.assertTransition(legacy, to))
                            .as(legacy + " -> " + to).isInstanceOf(InvalidStateTransitionException.class);
                }
            }
        }
        assertThatThrownBy(() -> ShipmentStatusPolicy.assertTransition(RETURNED, PLANNED))
                .isInstanceOf(InvalidStateTransitionException.class);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = { " ", "PLANNED", "planned", " Planned " })
    void creationAcceptsBlankOrPlanned(String status) {
        assertThatCode(() -> ShipmentStatusPolicy.assertCreatable(status)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = { "CONFIRMED", "DELIVERED", "RETURNED", "garbage" })
    void creationRejectsAnythingElse(String status) {
        assertThatThrownBy(() -> ShipmentStatusPolicy.assertCreatable(status))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("A shipment is always created with status PLANNED; use PATCH /{id}/status to change it");
    }
}
