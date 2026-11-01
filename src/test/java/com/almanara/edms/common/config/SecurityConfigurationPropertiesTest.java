package com.almanara.edms.common.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

import org.junit.jupiter.api.Test;
import org.springdoc.core.configuration.SpringDocConfiguration;
import org.springdoc.core.properties.SpringDocConfigProperties;
import org.springdoc.core.properties.SwaggerUiConfigProperties;
import org.springdoc.core.properties.SwaggerUiOAuthProperties;
import org.springdoc.webmvc.core.configuration.SpringDocWebMvcConfiguration;
import org.springdoc.webmvc.ui.SwaggerConfig;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.http.converter.autoconfigure.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.webmvc.autoconfigure.DispatcherServletAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.almanara.edms.security.jwt.AuthenticationUnavailableEntryPoint;
import com.almanara.edms.security.jwt.JwtAuthenticationFilter;
import com.almanara.edms.security.jwt.JwtService;
import com.almanara.edms.security.service.CustomUserDetailsService;
import com.almanara.edms.security.service.TokenBlacklistService;

import jakarta.servlet.Filter;

/**
 * F5 configuration: the shipped property files disable springdoc unless API_DOCS_ENABLED=true (prod always), expose
 * only the status-only health (SEC-01) and pin forwarded-header trust to none; with the real SecurityConfig, the flags really stop the
 * OpenAPI endpoints.
 */
class SecurityConfigurationPropertiesTest {

    @Configuration
    @EnableWebSecurity
    @Import({ SecurityConfig.class, AuthenticationUnavailableEntryPoint.class, OpenApiConfig.class })
    static class WebConfig {

        @Bean
        JwtService jwtService() {
            return new JwtService("0123456789abcdef0123456789abcdef-test-secret", "almanara-edms", 15, 30);
        }

        @Bean
        CustomUserDetailsService customUserDetailsService() {
            return mock(CustomUserDetailsService.class);
        }

        @Bean
        JwtAuthenticationFilter jwtAuthenticationFilter(JwtService jwt, CustomUserDetailsService users) {
            return new JwtAuthenticationFilter(jwt, users, mock(TokenBlacklistService.class));
        }
    }

    private static Properties effective(String profile) throws IOException {
        Properties properties = load("/application.properties");
        if (profile != null) {
            properties.putAll(load("/application-" + profile + ".properties"));
        }
        return properties;
    }

    private static Properties load(String resource) throws IOException {
        Properties properties = new Properties();
        try (InputStream in = SecurityConfigurationPropertiesTest.class.getResourceAsStream(resource)) {
            assertThat(in).as(resource).isNotNull();
            properties.load(in);
        }
        return properties;
    }

    private static final String API_DOCS_OPT_IN = "${API_DOCS_ENABLED:false}";

    @Test
    void prodDisablesSpringdocAndDevAndBaseOnlyEnableItOnRequest() throws IOException {
        Properties prod = effective("prod");
        assertThat(prod.getProperty("springdoc.api-docs.enabled")).isEqualTo("false");
        assertThat(prod.getProperty("springdoc.swagger-ui.enabled")).isEqualTo("false");

        for (Properties optIn : new Properties[] { effective(null), effective("dev") }) {
            assertThat(optIn.getProperty("springdoc.api-docs.enabled")).isEqualTo(API_DOCS_OPT_IN);
            assertThat(optIn.getProperty("springdoc.swagger-ui.enabled")).isEqualTo(API_DOCS_OPT_IN);
        }
    }

    @Test
    void actuatorExposesStatusOnlyHealthWithoutASeparateManagementPort() throws IOException {
        for (String profile : new String[] { null, "dev", "prod" }) {
            Properties properties = effective(profile);
            assertThat(properties.getProperty("management.endpoints.web.exposure.include")).as(profile)
                    .isEqualTo("health");
            assertThat(properties.getProperty("management.endpoint.health.show-details")).as(profile)
                    .isEqualTo("never");
            assertThat(properties.getProperty("management.endpoint.health.show-components")).as(profile)
                    .isEqualTo("never");
            assertThat(properties.getProperty("management.server.port")).as(profile).isNull();
            assertThat(properties.stringPropertyNames()).as(profile)
                    .noneMatch(name -> name.startsWith("management.endpoints.web.exposure.")
                            && !name.equals("management.endpoints.web.exposure.include"));
        }
    }

    @Test
    void forwardedHeadersAreTrustedOnlyBehindTheProductionProxy() throws IOException {
        // OD-B2: only prod runs behind the Caddy proxy; Tomcat's RemoteIpValve defaults trust private-network peers only
        assertThat(load("/application-dev.properties").getProperty("server.forward-headers-strategy")).isNull();
        for (String profile : new String[] { null, "dev", "prod" }) {
            Properties properties = effective(profile);
            assertThat(properties.getProperty("server.forward-headers-strategy")).as(profile)
                    .isEqualTo("prod".equals(profile) ? "native" : "none");
            if ("prod".equals(profile)) {
                // only the proxy's fixed Compose address is trusted, never Tomcat's private-network default
                assertThat(properties.getProperty("server.tomcat.remoteip.internal-proxies"))
                        .isEqualTo("${TRUSTED_PROXY_REGEX:172\\.30\\.0\\.10}");
                assertThat(properties.stringPropertyNames())
                        .filteredOn(name -> name.startsWith("server.tomcat.remoteip."))
                        .containsExactly("server.tomcat.remoteip.internal-proxies");
            } else {
                assertThat(properties.stringPropertyNames()).as(profile)
                        .noneMatch(name -> name.startsWith("server.tomcat.remoteip."));
            }
        }
    }

    @Test
    void prodSpringdocFlagsStopTheOpenApiEndpointsWithTheRealSecurityConfig() throws IOException {
        Properties prod = effective("prod");
        runner().withPropertyValues(
                "springdoc.api-docs.enabled=" + prod.getProperty("springdoc.api-docs.enabled"),
                "springdoc.swagger-ui.enabled=" + prod.getProperty("springdoc.swagger-ui.enabled"))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    MockMvc mvc = mvc(context);
                    mvc.perform(get("/v3/api-docs")).andExpect(status().isNotFound());
                    mvc.perform(get("/swagger-ui/index.html")).andExpect(status().isNotFound());
                });
    }

    @Test
    void baseAndDevServeNoOpenApiDocumentByDefault() throws IOException {
        Properties dev = effective("dev");
        runner().withPropertyValues(
                "springdoc.api-docs.enabled=" + dev.getProperty("springdoc.api-docs.enabled"),
                "springdoc.swagger-ui.enabled=" + dev.getProperty("springdoc.swagger-ui.enabled"))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    MockMvc mvc = mvc(context);
                    mvc.perform(get("/v3/api-docs")).andExpect(status().isNotFound());
                    mvc.perform(get("/swagger-ui/index.html")).andExpect(status().isNotFound());
                });
    }

    @Test
    void apiDocsEnabledServesTheOpenApiDocumentForLocalDevelopment() throws IOException {
        Properties dev = effective("dev");
        runner().withPropertyValues("API_DOCS_ENABLED=true",
                "springdoc.api-docs.enabled=" + dev.getProperty("springdoc.api-docs.enabled"),
                "springdoc.swagger-ui.enabled=" + dev.getProperty("springdoc.swagger-ui.enabled"))
                .run(context -> {
            assertThat(context).hasNotFailed();
            MockMvc mvc = mvc(context);
            mvc.perform(get("/v3/api-docs"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.info.title").value("Almanara EDMS API"));
            mvc.perform(get("/swagger-ui/index.html")).andExpect(status().isOk());
        });
    }

    private static WebApplicationContextRunner runner() {
        return new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(DispatcherServletAutoConfiguration.class,
                        WebMvcAutoConfiguration.class, JacksonAutoConfiguration.class,
                        HttpMessageConvertersAutoConfiguration.class, SpringDocConfiguration.class,
                        SpringDocConfigProperties.class, SpringDocWebMvcConfiguration.class, SwaggerConfig.class,
                        SwaggerUiConfigProperties.class, SwaggerUiOAuthProperties.class))
                .withUserConfiguration(WebConfig.class)
                .withPropertyValues("app.cors.allowed-origins=http://localhost");
    }

    private static MockMvc mvc(WebApplicationContext context) {
        return MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
    }
}
