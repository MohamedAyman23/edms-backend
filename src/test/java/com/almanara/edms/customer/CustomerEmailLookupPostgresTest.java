package com.almanara.edms.customer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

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
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.almanara.edms.common.config.JpaAuditingConfig;
import com.almanara.edms.common.service.SequenceNumberService;
import com.almanara.edms.customer.dto.CustomerRequest;
import com.almanara.edms.customer.entity.Customer;
import com.almanara.edms.customer.repository.CustomerRepository;
import com.almanara.edms.document.selection.DocumentSelectionRepository;
import com.almanara.edms.order.repository.OrderRepository;
import com.almanara.edms.support.LoopbackContainers;

/**
 * BR-039: customers.email has no unique constraint and create ignores inactive customers, so a soft-deleted and an
 * active customer can share an email. Update validation and findByEmail then use an Optional lookup over two rows.
 * Disposable container only; skipped (not passed) without Docker.
 */
@Testcontainers(disabledWithoutDocker = true)
class CustomerEmailLookupPostgresTest {

    private static final String EMAIL = "shared@example.com";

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
    void clean() {
        runner().run(ctx -> ctx.getBean(CustomerRepository.class).deleteAll());
    }

    private static Customer save(CustomerRepository repo, String code, String email, boolean active) {
        Customer c = new Customer();
        c.setCustomerCode(code);
        c.setCompanyName("Company " + code);
        c.setEmail(email);
        c.setActive(active);
        return repo.saveAndFlush(c);
    }

    @Test
    void anInactiveAndAnActiveCustomerCanShareAnEmail() {
        runner().run(ctx -> {
            CustomerRepository repo = ctx.getBean(CustomerRepository.class);
            save(repo, "C-OLD", EMAIL, false);
            // create-path check ignores inactive rows, so the second customer is accepted and persisted
            assertThat(repo.existsByEmailAndActiveTrue(EMAIL)).isFalse();
            save(repo, "C-NEW", EMAIL, true);
            assertThat(repo.count()).isEqualTo(2);
        });
    }

    @Test
    void serviceFindByEmailMustNotFailWhenAnInactiveCustomerSharesTheEmail() {
        runner().run(ctx -> {
            CustomerRepository repo = ctx.getBean(CustomerRepository.class);
            save(repo, "C-OLD", EMAIL, false);
            Customer active = save(repo, "C-NEW", EMAIL, true);

            CustomerMapper mapper = mock(CustomerMapper.class);
            CustomerService service = new CustomerService(repo, mapper, mock(DocumentSelectionRepository.class),
                    mock(SequenceNumberService.class), mock(OrderRepository.class));

            assertThatCode(() -> service.findByEmail(EMAIL)).doesNotThrowAnyException();
            verify(mapper).toResponse(org.mockito.ArgumentMatchers.argThat(
                    (Customer c) -> c.getId().equals(active.getId())));
        });
    }

    @Test
    void updatingAnotherCustomerToThatEmailIsADuplicateNotAnInternalError() {
        runner().run(ctx -> {
            CustomerRepository repo = ctx.getBean(CustomerRepository.class);
            save(repo, "C-OLD", EMAIL, false);
            save(repo, "C-NEW", EMAIL, true);
            Customer other = save(repo, "C-OTHER", "other@example.com", true);

            CustomerService service = new CustomerService(repo, mock(CustomerMapper.class),
                    mock(DocumentSelectionRepository.class), mock(SequenceNumberService.class),
                    mock(OrderRepository.class));
            CustomerRequest request = mock(CustomerRequest.class);
            when(request.email()).thenReturn(EMAIL);

            // the active C-NEW owns the email, so this must be a DuplicateResourceException (409), never a 500
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.update(other.getId(), request))
                    .isInstanceOf(com.almanara.edms.common.exception.DuplicateResourceException.class);
        });
    }

    @Test
    void updatingToAnEmailOnlyAnInactiveCustomerHasIsAllowed() {
        runner().run(ctx -> {
            CustomerRepository repo = ctx.getBean(CustomerRepository.class);
            save(repo, "C-OLD", EMAIL, false);
            Customer other = save(repo, "C-OTHER", "other@example.com", true);

            CustomerService service = new CustomerService(repo, mock(CustomerMapper.class),
                    mock(DocumentSelectionRepository.class), mock(SequenceNumberService.class),
                    mock(OrderRepository.class));
            CustomerRequest request = mock(CustomerRequest.class);
            when(request.email()).thenReturn(EMAIL);

            assertThatCode(() -> service.update(other.getId(), request)).doesNotThrowAnyException();
        });
    }

    @Test
    void serviceFindByEmailStillFindsAnInactiveOnlyCustomer() {
        runner().run(ctx -> {
            CustomerRepository repo = ctx.getBean(CustomerRepository.class);
            save(repo, "C-OLD", EMAIL, false);
            CustomerService service = new CustomerService(repo, mock(CustomerMapper.class),
                    mock(DocumentSelectionRepository.class), mock(SequenceNumberService.class),
                    mock(OrderRepository.class));

            assertThatCode(() -> service.findByEmail(EMAIL)).doesNotThrowAnyException();
        });
    }
}
