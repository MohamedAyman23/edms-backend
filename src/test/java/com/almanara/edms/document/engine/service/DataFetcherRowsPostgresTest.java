package com.almanara.edms.document.engine.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.data.jpa.autoconfigure.DataJpaRepositoriesAutoConfiguration;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.transaction.autoconfigure.TransactionAutoConfiguration;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.test.util.ReflectionTestUtils;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.almanara.edms.common.config.JpaAuditingConfig;
import com.almanara.edms.currency.CurrencyRepository;
import com.almanara.edms.currency.entity.Currency;
import com.almanara.edms.support.LoopbackContainers;

import jakarta.persistence.EntityManagerFactory;

/**
 * H4 against a real PostgreSQL: the actual Criteria "id IN (...) AND active" query, ordering, duplicates and the
 * inactive filter. Skipped (not passed) when Docker is unavailable.
 */
@Testcontainers(disabledWithoutDocker = true)
class DataFetcherRowsPostgresTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = LoopbackContainers.bind(new PostgreSQLContainer<>("postgres:16-alpine"));

    @Configuration
    @EntityScan("com.almanara.edms")
    @EnableJpaRepositories(basePackages = "com.almanara.edms")
    @Import(JpaAuditingConfig.class)
    static class TestConfig {
    }

    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(DataSourceAutoConfiguration.class,
                        TransactionAutoConfiguration.class, FlywayAutoConfiguration.class,
                        HibernateJpaAutoConfiguration.class, DataJpaRepositoriesAutoConfiguration.class))
                .withUserConfiguration(TestConfig.class)
                .withPropertyValues(
                        "spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                        "spring.datasource.username=" + POSTGRES.getUsername(),
                        "spring.datasource.password=" + POSTGRES.getPassword(),
                        "spring.flyway.schemas=edms",
                        "spring.flyway.create-schemas=true",
                        "spring.flyway.locations=classpath:db/migration",
                        "spring.jpa.hibernate.ddl-auto=none",
                        "spring.jpa.properties.hibernate.default_schema=edms");
    }

    @BeforeEach
    void cleanTables() throws SQLException {
        try (Connection c = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(),
                POSTGRES.getPassword()); Statement st = c.createStatement()) {
            st.execute("CREATE SCHEMA IF NOT EXISTS edms");
        }
        runner().run(context -> {
            try (Connection c = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(),
                    POSTGRES.getPassword()); Statement st = c.createStatement()) {
                st.execute("DELETE FROM edms.currencies");
            }
        });
    }

    private Currency currency(CurrencyRepository repository, String code, boolean active) {
        Currency currency = new Currency();
        currency.setCode(code);
        currency.setName("Name " + code);
        currency.setExchangeRate(BigDecimal.ONE);
        currency.setActive(active);
        return repository.saveAndFlush(currency);
    }

    private DataFetcherService fetcher(EntityManagerFactory emf) {
        DataFetcherService fetcher = new DataFetcherService();
        ReflectionTestUtils.setField(fetcher, "entityManager", SharedEntityManagerCreator.createSharedEntityManager(emf));
        return fetcher;
    }

    @Test
    void rowsComeBackInRequestedOrderWithDuplicatesAndWithoutIds() {
        runner().run(context -> {
            CurrencyRepository repository = context.getBean(CurrencyRepository.class);
            UUID usd = currency(repository, "USD", true).getId();
            UUID eur = currency(repository, "EUR", true).getId();
            UUID gbp = currency(repository, "GBP", true).getId();

            List<Map<String, Object>> rows = fetcher(context.getBean(EntityManagerFactory.class))
                    .fetchData(Currency.class, List.of(gbp, usd, gbp, eur), List.of("code"));

            assertThat(rows).extracting(r -> r.get("code")).containsExactly("GBP", "USD", "GBP", "EUR");
            assertThat(rows).allSatisfy(r -> assertThat(r).containsOnlyKeys("code"));
        });
    }

    @Test
    void inactiveAndUnknownIdsFailInsteadOfBeingDropped() {
        runner().run(context -> {
            CurrencyRepository repository = context.getBean(CurrencyRepository.class);
            UUID usd = currency(repository, "USD", true).getId();
            UUID gone = currency(repository, "EUR", false).getId();
            DataFetcherService fetcher = fetcher(context.getBean(EntityManagerFactory.class));

            assertThatThrownBy(() -> fetcher.fetchData(Currency.class, List.of(usd, gone), List.of("code")))
                    .isInstanceOf(com.almanara.edms.document.engine.exception.MissingSelectedRowsException.class)
                    .hasMessage("Selected rows are missing or inactive for Currency: 1");
            assertThatThrownBy(() -> fetcher.fetchData(Currency.class, List.of(usd, UUID.randomUUID()),
                    List.of("code"))).isInstanceOf(com.almanara.edms.document.engine.exception.MissingSelectedRowsException.class)
                    .hasMessage("Selected rows are missing or inactive for Currency: 1");

            assertThat(fetcher.countMissingRows(Currency.class, List.of(usd, gone, UUID.randomUUID(), usd)))
                    .isEqualTo(2);
            assertThat(fetcher.countMissingRows(Currency.class, List.of(usd, usd))).isZero();
        });
    }
}
