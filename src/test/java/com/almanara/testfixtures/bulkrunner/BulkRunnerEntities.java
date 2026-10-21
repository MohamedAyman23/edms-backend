package com.almanara.testfixtures.bulkrunner;

import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Test-owned entities of {@code BulkTransactionRunnerPostgresTest}. They live outside {@code com.almanara.edms} on
 * purpose: the many test contexts that scan {@code com.almanara.edms} for entities must not pick them up, because a
 * context that validates the schema (BR-043, {@code TemplateVersionDefinitionPostgresTest}) fails on their tables.
 */
public final class BulkRunnerEntities {

    private BulkRunnerEntities() {
    }

    @Entity
    @Table(name = "x_probe")
    public static class Probe {
        @Id
        @Column(name = "id")
        private UUID id;
        @Column(name = "code")
        private String code;

        protected Probe() {
        }

        public Probe(UUID id, String code) {
            this.id = id;
            this.code = code;
        }
    }

    @Entity
    @Table(name = "x_child")
    public static class Child {
        @Id
        @Column(name = "id")
        private UUID id;
        @Column(name = "parent_id")
        private UUID parentId;

        protected Child() {
        }

        public Child(UUID id, UUID parentId) {
            this.id = id;
            this.parentId = parentId;
        }
    }
}
