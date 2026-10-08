package com.almanara.edms.product;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import com.almanara.edms.common.entity.UserStatus;
import com.almanara.edms.common.exception.DuplicateResourceException;
import com.almanara.edms.common.service.SequenceNumberService;
import com.almanara.edms.document.selection.DocumentSelectionRepository;
import com.almanara.edms.product.dto.ProductRequest;
import com.almanara.edms.product.entity.Product;

/** B3: the update keeps the product code unless a different, unique, non-blank one is supplied. */
class ProductServiceUpdateTest {

    private final ProductRepository repository = mock(ProductRepository.class);
    private ProductService service;
    private UUID id;
    private Product existing;

    @BeforeEach
    void setUp() {
        service = new ProductService(repository, new ProductMapperImpl(), mock(DocumentSelectionRepository.class),
                mock(SequenceNumberService.class));
        id = UUID.randomUUID();
        existing = new Product();
        existing.setId(id);
        existing.setActive(true);
        existing.setProductCode("PRD-26-10-001");
        existing.setProductName("Old name");
        existing.setUserStatus(UserStatus.INACTIVE);
        when(repository.findById(id)).thenReturn(Optional.of(existing));
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = { "   " })
    void omittedOrBlankCodeKeepsTheExistingCodeAndStatus(String code) {
        service.update(id, request(code, "New name"));

        assertThat(existing.getProductCode()).isEqualTo("PRD-26-10-001");
        assertThat(existing.getUserStatus()).isEqualTo(UserStatus.INACTIVE);
        assertThat(existing.getProductName()).isEqualTo("New name");
        verify(repository).save(existing);
        verify(repository, never()).findByProductCode(any());
    }

    @Test
    void sameCodeDoesNotRunTheUniquenessCheck() {
        service.update(id, request("PRD-26-10-001", "New name"));

        assertThat(existing.getProductCode()).isEqualTo("PRD-26-10-001");
        verify(repository, never()).findByProductCode(any());
    }

    @Test
    void changedUniqueCodeIsCheckedAndApplied() {
        when(repository.findByProductCode("PRD-26-10-777")).thenReturn(Optional.empty());

        service.update(id, request("PRD-26-10-777", "New name"));

        verify(repository).findByProductCode("PRD-26-10-777");
        assertThat(existing.getProductCode()).isEqualTo("PRD-26-10-777");
    }

    @Test
    void duplicateCodeOfAnotherProductFailsWithoutSaving() {
        Product other = new Product();
        other.setId(UUID.randomUUID());
        other.setProductCode("PRD-26-10-777");
        when(repository.findByProductCode("PRD-26-10-777")).thenReturn(Optional.of(other));

        assertThatThrownBy(() -> service.update(id, request("PRD-26-10-777", "New name")))
                .isInstanceOf(DuplicateResourceException.class);

        verify(repository, never()).save(any());
        assertThat(existing.getProductCode()).isEqualTo("PRD-26-10-001");
    }

    private static ProductRequest request(String productCode, String name) {
        return new ProductRequest(productCode, name, null, null, null, null, null, null, null, null);
    }
}
