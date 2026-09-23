package com.almanara.edms.common.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;

@Configuration
public class OpenApiConfig {

        @Bean
        public OpenAPI customOpenAPI() {
                return new OpenAPI()
                                .info(new Info()
                                                .title("Almanara EDMS API")
                                                .description("Export Documentation Management System")
                                                .version("1.0.0")
                                                .contact(new Contact()
                                                                .name("Almanara")
                                                                .email("info@almanaraeg.com")
                                                                .url("https://www.almanaraeg.com"))
                                                .license(new License()
                                                                .name("Proprietary")
                                                                .url("https://www.almanaraeg.com")))
                                .components(new Components()
                                                .addSecuritySchemes("bearerAuth",
                                                                new SecurityScheme()
                                                                                .type(SecurityScheme.Type.HTTP)
                                                                                .scheme("bearer")
                                                                                .bearerFormat("JWT")
                                                                                .description("Enter JWT token")))
                                .addSecurityItem(new SecurityRequirement().addList("bearerAuth"));
        }
}