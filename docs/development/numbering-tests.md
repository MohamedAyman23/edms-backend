# Numbering regression tests

Run `mvn -B -ntp test` with Java 21 or later for the allocation and service tests.
They cover custom starts, yearly/monthly boundaries, skipped periods, `NEVER`,
legacy-counter adoption, timezone boundaries and protection of issued series.

The PostgreSQL tests execute when `EDMS_TEST_JDBC_URL` is set. They create and
drop isolated schemas in the specified **test** database and require a user with
schema-creation permission. Do not point these tests at a production database.

```bash
export EDMS_TEST_JDBC_URL=jdbc:postgresql://localhost:5432/edms_test
export EDMS_TEST_JDBC_USER=edms_test
export EDMS_TEST_JDBC_PASSWORD=edms_test
mvn -B -ntp verify
```

Without the URL the PostgreSQL classes are reported as skipped. The GitHub
Actions workflow provisions PostgreSQL 16 and supplies these variables, so its
migration/concurrent-allocation tests execute on every pull request. These tests
need no Redis, RabbitMQ, R2 or email credentials.

V12 changes the stored counter to the last allocated value, including the
legacy formatter's extra increment. It must be deployed with the new allocator;
stop old application instances first. An out-of-range migrated counter causes
the migration transaction to roll back rather than wrap or reuse a number.
