package com.almanara.edms.security.repository;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Method;
import java.util.Arrays;

import org.junit.jupiter.api.Test;
import org.springframework.data.core.PropertyReferenceException;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.parser.PartTree;

import com.almanara.edms.security.entity.PasswordResetToken;

class PasswordResetTokenRepositoryTest {

    // Spring Data derives a query from every method without @Query when the
    // application starts; a method naming a missing property (e.g. findByToken
    // after the token -> tokenHash rename) stops startup with a
    // PropertyReferenceException. Run the same derivation here.
    @Test
    void derivedQueryMethodsReferenceExistingProperties() {
        Arrays.stream(PasswordResetTokenRepository.class.getDeclaredMethods())
                .filter(method -> !method.isDefault() && !method.isAnnotationPresent(Query.class))
                .map(Method::getName)
                .forEach(name -> assertThatCode(() -> new PartTree(name, PasswordResetToken.class))
                        .as("derived query %s", name)
                        .doesNotThrowAnyException());
    }

    // Guards the check above: the stale name is rejected, the current property is not
    @Test
    void derivationRejectsTheRenamedTokenProperty() {
        assertThatThrownBy(() -> new PartTree("findByToken", PasswordResetToken.class))
                .isInstanceOf(PropertyReferenceException.class)
                .hasMessageContaining("token");
        assertThatCode(() -> new PartTree("findByTokenHash", PasswordResetToken.class))
                .doesNotThrowAnyException();
    }
}
