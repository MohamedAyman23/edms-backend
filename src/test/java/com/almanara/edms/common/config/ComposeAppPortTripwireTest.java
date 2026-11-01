package com.almanara.edms.common.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/**
 * TRIPWIRE, not an endorsement. It records the app's current published mapping {@code "8080:8080"} (all host
 * interfaces) in {@code docker-compose.yml} and {@code docker-compose.prod.yml}, which
 * {@code docs/deployment/go-live-security-requirements.md} section 2 depends on. A change to either mapping fails this
 * test on purpose: revisit that runbook, then update the test. It also pins the RabbitMQ base ports to loopback on
 * 5673/15673 (the preserved workaround for a Windows RabbitMQ that owns 5672). Read-only parse of the compose files; no
 * {@code .env} file is read.
 */
class ComposeAppPortTripwireTest {

    @SuppressWarnings("unchecked")
    private static Map<String, Object> service(String file, String name) throws IOException {
        try (Reader in = Files.newBufferedReader(Path.of(file))) {
            Map<String, Object> compose = new Yaml().load(in);
            return (Map<String, Object>) ((Map<String, Object>) compose.get("services")).get(name);
        }
    }

    private static List<String> ports(String file, String service) throws IOException {
        Object ports = service(file, service).get("ports");
        assertThat(ports).as(file + " " + service + " ports").isInstanceOf(List.class);
        return ((List<?>) ports).stream().map(String::valueOf).toList();
    }

    @Test
    void theAppIsPublishedOnAllInterfacesInTheBaseAndProdFiles() throws IOException {
        assertThat(ports("docker-compose.yml", "app")).containsExactly("8080:8080");
        assertThat(ports("docker-compose.prod.yml", "app")).containsExactly("8080:8080");
    }

    @Test
    void theRabbitMqBasePortsStayOnLoopbackAndTheWorkaroundPorts() throws IOException {
        assertThat(ports("docker-compose.yml", "rabbitmq"))
                .containsExactly("127.0.0.1:5673:5672", "127.0.0.1:15673:15672");
    }
}
