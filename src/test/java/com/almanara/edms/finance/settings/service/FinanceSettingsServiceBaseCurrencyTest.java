package com.almanara.edms.finance.settings.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.finance.settings.dto.FinanceSettingsRequest;
import com.almanara.edms.finance.settings.entity.FinanceSettings;
import com.almanara.edms.finance.settings.mapper.FinanceSettingsMapper;
import com.almanara.edms.finance.settings.repository.FinanceSettingsRepository;

/** B7: the base currency may not change while stored money would be silently relabelled. */
class FinanceSettingsServiceBaseCurrencyTest {

    private final FinanceSettingsRepository repository = mock(FinanceSettingsRepository.class);
    private final MoneyRecordProbe probe = mock(MoneyRecordProbe.class);
    private FinanceSettingsService service;
    private FinanceSettings settings;

    @BeforeEach
    void setUp() {
        service = new FinanceSettingsService(repository, mock(FinanceSettingsMapper.class),
                mock(AuditLogService.class), List.of(probe));
        settings = new FinanceSettings();
        settings.setId(UUID.randomUUID());
        settings.setBaseCurrency("USD");
        when(repository.findFirstByActiveTrue()).thenReturn(Optional.of(settings));
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(probe.source()).thenReturn("orders");
    }

    @Test
    void changeIsRefusedWhenMoneyRecordsExist() {
        when(probe.hasMoneyRecords()).thenReturn(true);

        assertThatThrownBy(() -> service.update(request("EUR")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("orders");
        assertThat(settings.getBaseCurrency()).isEqualTo("USD");
        verify(repository, never()).save(any());
    }

    @Test
    void changeIsAllowedWhenNoMoneyRecordsExistAndCodeIsNormalised() {
        when(probe.hasMoneyRecords()).thenReturn(false);

        service.update(request("eur"));

        assertThat(settings.getBaseCurrency()).isEqualTo("EUR");
    }

    @Test
    void unchangedCurrencyIsAlwaysAllowedEvenWithMoneyRecords() {
        when(probe.hasMoneyRecords()).thenReturn(true);

        service.update(request("usd"));

        assertThat(settings.getBaseCurrency()).isEqualTo("USD");
        verify(repository).save(settings);
    }

    @Test
    void invalidCurrencyCodeIsRejected() {
        assertThatThrownBy(() -> service.update(request("XXQ"))).isInstanceOf(IllegalArgumentException.class);
    }

    // ------------------------------------------------------------ missing settings row fails loudly

    @Test
    void baseCurrencyFailsInsteadOfDefaultingWhenTheSettingsRowIsMissing() {
        when(repository.findFirstByActiveTrue()).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getBaseCurrency())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Finance settings row is missing");
    }

    @Test
    void paymentTermsFailWhenTheSettingsRowIsMissing() {
        when(repository.findFirstByActiveTrue()).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getDefaultPaymentTermsDays())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Finance settings row is missing");
    }

    @Test
    void unsetPaymentTermsOnAnExistingRowAreStillNull() {
        settings.setDefaultPaymentTermsDays(null);

        assertThat(service.getDefaultPaymentTermsDays()).isNull();
        assertThat(service.getBaseCurrency()).isEqualTo("USD");
    }

    private static FinanceSettingsRequest request(String baseCurrency) {
        return new FinanceSettingsRequest(baseCurrency, 1, null, 30);
    }
}
