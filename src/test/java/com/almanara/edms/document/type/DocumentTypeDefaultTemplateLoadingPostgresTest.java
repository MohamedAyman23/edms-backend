package com.almanara.edms.document.type;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;

import javax.sql.DataSource;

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
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.almanara.edms.common.config.JpaAuditingConfig;
import com.almanara.edms.document.type.entity.DocumentType;
import com.almanara.edms.support.LoopbackContainers;

/**
 * Spec 011 T030 completion: {@code DocumentType.defaultTemplate} is a lazy association, and the bulk orchestrator is
 * deliberately not transactional and runs with {@code spring.jpa.open-in-view=false}. It reads the type's default
 * template (active flag and format) from the entities {@code findAllById} returns, so those must come back with the
 * template loaded. The context here has no web layer and no surrounding transaction, so the returned entities are
 * detached exactly as they are in the orchestrator. Disposable container only; skipped (not passed) without Docker.
 */
@Testcontainers(disabledWithoutDocker = true)
class DocumentTypeDefaultTemplateLoadingPostgresTest {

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
                        "spring.jpa.open-in-view=false",
                        "spring.jpa.properties.hibernate.default_schema=edms");
    }

    @Test
    void theDefaultTemplateOfADetachedTypeFromFindAllByIdCanBeReadWithoutASession() {
        runner().run(ctx -> {
            JdbcTemplate jdbc = new JdbcTemplate(ctx.getBean(DataSource.class));
            UUID withTemplate = type(jdbc, "DT" + tag(), true);
            UUID withoutTemplate = type(jdbc, "DN" + tag(), false);

            // no transaction around this call or the reads below: the entities are detached, like the orchestrator's
            List<DocumentType> found = ctx.getBean(DocumentTypeRepository.class)
                    .findAllById(List.of(withTemplate, withoutTemplate));

            DocumentType typed = found.stream().filter(t -> t.getId().equals(withTemplate)).findFirst().orElseThrow();
            DocumentType plain = found.stream().filter(t -> t.getId().equals(withoutTemplate)).findFirst()
                    .orElseThrow();
            assertThat(typed.getDefaultTemplate()).isNotNull();
            assertThat(typed.getDefaultTemplate().isActive()).isTrue();
            assertThat(typed.getDefaultTemplate().getFormat()).isEqualTo("EXCEL");
            assertThat(plain.getDefaultTemplate()).isNull();
        });
    }

    private static String tag() {
        return UUID.randomUUID().toString().substring(0, 6).toUpperCase();
    }

    /** A document type, with an active EXCEL template as its default when {@code withDefault}. */
    private static UUID type(JdbcTemplate jdbc, String code, boolean withDefault) {
        UUID typeId = UUID.randomUUID();
        jdbc.update("insert into edms.document_types(id, code, name) values (?,?,?)", typeId, code, code + " type");
        if (withDefault) {
            UUID templateId = UUID.randomUUID();
            jdbc.update("insert into edms.templates(id, document_type_id, name, format) values (?,?,?,?)",
                    templateId, typeId, "Template " + templateId, "EXCEL");
            jdbc.update("update edms.document_types set default_template_id = ? where id = ?", templateId, typeId);
        }
        return typeId;
    }
}
