package com.almanara.edms.document.template;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.UUID;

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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.almanara.edms.common.config.JpaAuditingConfig;
import com.almanara.edms.document.template.entity.Template;
import com.almanara.edms.document.template.entity.TemplateVersion;
import com.almanara.edms.document.template.repository.TemplateVersionRepository;
import com.almanara.edms.support.LoopbackContainers;

/**
 * BR-043: every entity must pass Hibernate schema validation against a freshly migrated database, and
 * TemplateVersion.definition (TEXT column) must round-trip a JSON document unchanged.
 * Disposable container only; skipped (not passed) without Docker.
 */
@Testcontainers(disabledWithoutDocker = true)
class TemplateVersionDefinitionPostgresTest {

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
                        "spring.jpa.hibernate.ddl-auto=validate",
                        "spring.jpa.properties.hibernate.default_schema=edms");
    }

    @Test
    void everyEntityValidatesAgainstTheMigratedSchema() {
        runner().run(ctx -> assertThat(ctx).hasNotFailed());
    }

    @Test
    void definitionRoundTripsUnchanged() {
        String json = "{\"pages\": [{\"id\":1,  \"label\":\"Ünï\"}],\n \"b\": true}";
        runner().run(ctx -> {
            try (Connection c = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(),
                    POSTGRES.getPassword()); Statement st = c.createStatement()) {
                st.execute("insert into edms.document_types(code,name) values('TDEF','TDEF')");
                st.execute("insert into edms.templates(document_type_id,name,format) "
                        + "select id,'t','PDF' from edms.document_types where code='TDEF'");
            }
            TemplateVersionRepository repo = ctx.getBean(TemplateVersionRepository.class);
            jakarta.persistence.EntityManager em = ctx.getBean(jakarta.persistence.EntityManager.class);
            TransactionTemplate tx = new TransactionTemplate(ctx.getBean(PlatformTransactionManager.class));

            UUID id = tx.execute(s -> {
                Template t = em.createQuery("from Template", Template.class).getResultList().get(0);
                TemplateVersion v = new TemplateVersion();
                v.setTemplate(t);
                v.setVersionNumber(1);
                v.setSourceType(TemplateVersion.SourceType.DESIGNER);
                v.setDefinition(json);
                return repo.saveAndFlush(v).getId();
            });

            String read = tx.execute(s -> repo.findById(id).orElseThrow().getDefinition());
            assertThat(read).isEqualTo(json);
            try (Connection c = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(),
                    POSTGRES.getPassword()); Statement st = c.createStatement();
                    ResultSet rs = st.executeQuery("select definition from edms.template_versions where id='" + id + "'")) {
                rs.next();
                assertThat(rs.getString(1)).isEqualTo(json);
            }
        });
    }
}
