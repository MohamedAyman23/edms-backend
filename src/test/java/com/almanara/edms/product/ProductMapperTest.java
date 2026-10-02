package com.almanara.edms.product;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import com.almanara.edms.common.entity.UserStatus;
import com.almanara.edms.product.dto.ProductRequest;
import com.almanara.edms.product.entity.Product;

/** B3: a valid update payload must not null (or blank) the NOT NULL product_code / user_status columns. */
class ProductMapperTest {

    private final ProductMapper mapper = new ProductMapperImpl();

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = { "   ", "PRD-99-99-999" })
    void productCodeIsNeverCopiedByTheMapper(String requestCode) {
        Product product = existing(UserStatus.ACTIVE);

        mapper.updateEntityFromRequest(request(requestCode, null), product);

        assertThat(product.getProductCode()).isEqualTo("PRD-26-10-001");
    }

    @Test
    void omittedUserStatusKeepsTheCurrentValue() {
        Product product = existing(UserStatus.INACTIVE);

        mapper.updateEntityFromRequest(request(null, null), product);

        assertThat(product.getUserStatus()).isEqualTo(UserStatus.INACTIVE);
    }

    @Test
    void suppliedUserStatusIsStillApplied() {
        Product product = existing(UserStatus.ACTIVE);

        mapper.updateEntityFromRequest(request(null, "INACTIVE"), product);

        assertThat(product.getUserStatus()).isEqualTo(UserStatus.INACTIVE);
    }

    @Test
    void ordinaryFieldsStillUpdate() {
        Product product = existing(UserStatus.ACTIVE);

        mapper.updateEntityFromRequest(request(null, null), product);

        assertThat(product.getProductName()).isEqualTo("New name");
        assertThat(product.getCategory()).isEqualTo("New category");
        assertThat(product.getHsCode()).isEqualTo("1234.56");
        assertThat(product.getBrand()).isEqualTo("New brand");
    }

    private static Product existing(UserStatus status) {
        Product product = new Product();
        product.setProductCode("PRD-26-10-001");
        product.setProductName("Old name");
        product.setCategory("Old category");
        product.setUserStatus(status);
        return product;
    }

    private static ProductRequest request(String productCode, String userStatus) {
        return new ProductRequest(productCode, "New name", "New category", "1234.56", null, "New brand", null, null,
                null, userStatus);
    }
}
