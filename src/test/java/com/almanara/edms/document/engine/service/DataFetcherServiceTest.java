package com.almanara.edms.document.engine.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import com.almanara.edms.order.entity.Order;

class DataFetcherServiceTest {

    private final DataFetcherService service = new DataFetcherService();

    // D13: invoice finance extraction reads selections from the "orders" table
    @Test
    void ordersTableIsRegistered() {
        assertThat(service.isTableRegistered("orders")).isTrue();
        assertThat(service.resolveEntityClass("ORDERS")).isEqualTo(Order.class);
    }

    // H2: every registered table/alias needs an entity-level READ authority
    @Test
    void everyRegisteredTableHasAReadAuthority() {
        for (String table : service.getRegisteredTables()) {
            assertThat(service.requiredReadAuthority(table)).as(table).isNotBlank().endsWith("_READ");
        }
    }

    // H2: no authority is invented — each one is seeded by a migration
    @Test
    void everyMappedAuthorityIsASeededPermission() throws IOException {
        String migrations;
        try (Stream<Path> files = Files.list(Path.of("src/main/resources/db/migration"))) {
            migrations = files.filter(f -> f.toString().endsWith(".sql")).map(f -> {
                try {
                    return Files.readString(f);
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
            }).collect(Collectors.joining("\n"));
        }

        List<String> authorities = service.getRegisteredTables().stream().map(service::requiredReadAuthority)
                .distinct().toList();
        for (String authority : authorities) {
            assertThat(Pattern.compile("\\(gen_random_uuid\\(\\),\\s*'" + authority + "'").matcher(migrations).find())
                    .as(authority).isTrue();
        }
    }

    @Test
    void sensitiveAndAliasTablesMapToTheirEntityAuthority() {
        assertThat(service.requiredReadAuthority("employees")).isEqualTo("EMPLOYEE_READ");
        assertThat(service.requiredReadAuthority("SYSTEM_SETTINGS")).isEqualTo("SETTINGS_READ");
        assertThat(service.requiredReadAuthority("loading_ports")).isEqualTo("PORT_READ");
        assertThat(service.requiredReadAuthority("discharge_ports")).isEqualTo("PORT_READ");
        assertThat(service.requiredReadAuthority("ports")).isEqualTo("PORT_READ");
        assertThat(service.requiredReadAuthority("unknown")).isNull();
        assertThat(service.requiredReadAuthority(null)).isNull();
    }
}
