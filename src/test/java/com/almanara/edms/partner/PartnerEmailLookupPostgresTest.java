package com.almanara.edms.partner;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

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
import com.almanara.edms.common.exception.DuplicateResourceException;
import com.almanara.edms.common.service.SequenceNumberService;
import com.almanara.edms.company.CompanyMapper;
import com.almanara.edms.company.CompanyRepository;
import com.almanara.edms.company.CompanyService;
import com.almanara.edms.company.dto.CompanyRequest;
import com.almanara.edms.company.entity.Company;
import com.almanara.edms.document.selection.DocumentSelectionRepository;
import com.almanara.edms.freightforwarder.FreightForwarderMapper;
import com.almanara.edms.freightforwarder.FreightForwarderRepository;
import com.almanara.edms.freightforwarder.FreightForwarderService;
import com.almanara.edms.freightforwarder.dto.FreightForwarderRequest;
import com.almanara.edms.freightforwarder.entity.FreightForwarder;
import com.almanara.edms.supplier.SupplierMapper;
import com.almanara.edms.supplier.SupplierRepository;
import com.almanara.edms.supplier.SupplierService;
import com.almanara.edms.supplier.dto.SupplierRequest;
import com.almanara.edms.supplier.entity.Supplier;
import com.almanara.edms.support.LoopbackContainers;

/**
 * BR-039 siblings: companies, suppliers and freight forwarders have no unique email constraint and their create
 * check ignores inactive rows, so an inactive and an active row can share an email. Lookups and update validation
 * must not fail on two rows. Disposable container only; skipped (not passed) without Docker.
 */
@Testcontainers(disabledWithoutDocker = true)
class PartnerEmailLookupPostgresTest {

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
        runner().run(ctx -> {
            ctx.getBean(CompanyRepository.class).deleteAll();
            ctx.getBean(SupplierRepository.class).deleteAll();
            ctx.getBean(FreightForwarderRepository.class).deleteAll();
        });
    }

    // ---------------------------------------------------------------- companies

    private static Company company(CompanyRepository repo, String name, String email, boolean active) {
        Company c = new Company();
        c.setCompanyName(name);
        c.setEmail(email);
        c.setActive(active);
        return repo.saveAndFlush(c);
    }

    private static CompanyService companyService(CompanyRepository repo) {
        return new CompanyService(repo, mock(CompanyMapper.class), mock(DocumentSelectionRepository.class));
    }

    @Test
    void companyFindByEmailDoesNotFailWhenAnInactiveCompanyShares() {
        runner().run(ctx -> {
            CompanyRepository repo = ctx.getBean(CompanyRepository.class);
            company(repo, "Old", EMAIL, false);
            company(repo, "New", EMAIL, true);
            assertThatCode(() -> companyService(repo).findByEmail(EMAIL)).doesNotThrowAnyException();
        });
    }

    @Test
    void companyUpdateToAnActiveCompanysEmailIsADuplicateNotAnInternalError() {
        runner().run(ctx -> {
            CompanyRepository repo = ctx.getBean(CompanyRepository.class);
            company(repo, "Old", EMAIL, false);
            company(repo, "New", EMAIL, true);
            Company other = company(repo, "Other", "other@example.com", true);
            CompanyRequest request = mock(CompanyRequest.class);
            when(request.email()).thenReturn(EMAIL);
            assertThatThrownBy(() -> companyService(repo).update(other.getId(), request))
                    .isInstanceOf(DuplicateResourceException.class);
        });
    }

    @Test
    void companyFindByEmailStillFindsAnInactiveOnlyCompany() {
        runner().run(ctx -> {
            CompanyRepository repo = ctx.getBean(CompanyRepository.class);
            company(repo, "Old", EMAIL, false);
            assertThatCode(() -> companyService(repo).findByEmail(EMAIL)).doesNotThrowAnyException();
        });
    }

    // ---------------------------------------------------------------- suppliers

    private static Supplier supplier(SupplierRepository repo, String code, String email, boolean active) {
        Supplier s = new Supplier();
        s.setSupplierCode(code);
        s.setCompanyName("Supplier " + code);
        s.setEmail(email);
        s.setActive(active);
        return repo.saveAndFlush(s);
    }

    private static SupplierService supplierService(SupplierRepository repo) {
        return new SupplierService(repo, mock(SupplierMapper.class), mock(DocumentSelectionRepository.class),
                mock(SequenceNumberService.class));
    }

    @Test
    void supplierFindByEmailDoesNotFailWhenAnInactiveSupplierShares() {
        runner().run(ctx -> {
            SupplierRepository repo = ctx.getBean(SupplierRepository.class);
            supplier(repo, "S-OLD", EMAIL, false);
            supplier(repo, "S-NEW", EMAIL, true);
            assertThatCode(() -> supplierService(repo).findByEmail(EMAIL)).doesNotThrowAnyException();
        });
    }

    @Test
    void supplierUpdateToAnActiveSuppliersEmailIsADuplicateNotAnInternalError() {
        runner().run(ctx -> {
            SupplierRepository repo = ctx.getBean(SupplierRepository.class);
            supplier(repo, "S-OLD", EMAIL, false);
            supplier(repo, "S-NEW", EMAIL, true);
            Supplier other = supplier(repo, "S-OTHER", "other@example.com", true);
            SupplierRequest request = mock(SupplierRequest.class);
            when(request.email()).thenReturn(EMAIL);
            assertThatThrownBy(() -> supplierService(repo).update(other.getId(), request))
                    .isInstanceOf(DuplicateResourceException.class);
        });
    }

    @Test
    void supplierFindByEmailStillFindsAnInactiveOnlySupplier() {
        runner().run(ctx -> {
            SupplierRepository repo = ctx.getBean(SupplierRepository.class);
            supplier(repo, "S-OLD", EMAIL, false);
            assertThatCode(() -> supplierService(repo).findByEmail(EMAIL)).doesNotThrowAnyException();
        });
    }

    // ---------------------------------------------------------------- freight forwarders

    private static FreightForwarder forwarder(FreightForwarderRepository repo, String name, String email,
            boolean active) {
        FreightForwarder f = new FreightForwarder();
        f.setCompanyName(name);
        f.setEmail(email);
        f.setActive(active);
        return repo.saveAndFlush(f);
    }

    private static FreightForwarderService forwarderService(FreightForwarderRepository repo) {
        return new FreightForwarderService(repo, mock(FreightForwarderMapper.class));
    }

    @Test
    void forwarderFindByEmailDoesNotFailWhenAnInactiveForwarderShares() {
        runner().run(ctx -> {
            FreightForwarderRepository repo = ctx.getBean(FreightForwarderRepository.class);
            forwarder(repo, "Old", EMAIL, false);
            forwarder(repo, "New", EMAIL, true);
            assertThatCode(() -> forwarderService(repo).findByEmail(EMAIL)).doesNotThrowAnyException();
        });
    }

    @Test
    void forwarderUpdateToAnActiveForwardersEmailIsADuplicateNotAnInternalError() {
        runner().run(ctx -> {
            FreightForwarderRepository repo = ctx.getBean(FreightForwarderRepository.class);
            forwarder(repo, "Old", EMAIL, false);
            forwarder(repo, "New", EMAIL, true);
            FreightForwarder other = forwarder(repo, "Other", "other@example.com", true);
            FreightForwarderRequest request = mock(FreightForwarderRequest.class);
            when(request.email()).thenReturn(EMAIL);
            assertThatThrownBy(() -> forwarderService(repo).update(other.getId(), request))
                    .isInstanceOf(DuplicateResourceException.class);
        });
    }

    @Test
    void forwarderFindByEmailStillFindsAnInactiveOnlyForwarder() {
        runner().run(ctx -> {
            FreightForwarderRepository repo = ctx.getBean(FreightForwarderRepository.class);
            forwarder(repo, "Old", EMAIL, false);
            assertThatCode(() -> forwarderService(repo).findByEmail(EMAIL)).doesNotThrowAnyException();
        });
    }
}
