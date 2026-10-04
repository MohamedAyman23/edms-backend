package com.almanara.edms.document.engine.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.test.util.ReflectionTestUtils;

import jakarta.persistence.EntityManagerFactory;

/** The configurable document limits: the shipped values are the documented defaults, and configured values are used. */
class DocumentLimitsConfigurationTest {

    @Configuration
    static class FetcherConfig {
        /** Only so that the fetcher's @PersistenceContext can be satisfied; no query is run. */
        @Bean
        EntityManagerFactory entityManagerFactory() {
            return org.mockito.Mockito.mock(EntityManagerFactory.class);
        }

        @Bean
        DataFetcherService dataFetcherService() {
            return new DataFetcherService();
        }
    }

    @Test
    void applicationPropertiesShipTheDocumentedDefaults() throws IOException {
        Properties properties = new Properties();
        try (InputStream in = getClass().getResourceAsStream("/application.properties")) {
            properties.load(in);
        }

        assertThat(properties.getProperty("app.document.max-selected-rows"))
                .isEqualTo(String.valueOf(DataFetcherService.DEFAULT_MAX_SELECTED_ROWS));
        assertThat(properties.getProperty("app.document.max-child-rows"))
                .isEqualTo(String.valueOf(DataFetcherService.DEFAULT_MAX_CHILD_ROWS)).isEqualTo("5000");
        assertThat(properties.getProperty("app.document.max-expanded-rows"))
                .isEqualTo(String.valueOf(DataFetcherService.DEFAULT_MAX_EXPANDED_ROWS)).isEqualTo("10000");
    }

    @Test
    void configuredValuesReachTheFetcherAndTheDefaultsApplyWithoutThem() {
        new ApplicationContextRunner().withUserConfiguration(FetcherConfig.class)
                .withPropertyValues("app.document.max-child-rows=7", "app.document.max-expanded-rows=11")
                .run(context -> {
                    DataFetcherService fetcher = context.getBean(DataFetcherService.class);
                    assertThat(ReflectionTestUtils.getField(fetcher, "maxChildRows")).isEqualTo(7);
                    assertThat(ReflectionTestUtils.getField(fetcher, "maxExpandedRows")).isEqualTo(11);
                });

        new ApplicationContextRunner().withUserConfiguration(FetcherConfig.class).run(context -> {
            DataFetcherService fetcher = context.getBean(DataFetcherService.class);
            assertThat(ReflectionTestUtils.getField(fetcher, "maxChildRows")).isEqualTo(5000);
            assertThat(ReflectionTestUtils.getField(fetcher, "maxExpandedRows")).isEqualTo(10000);
        });
    }
}
