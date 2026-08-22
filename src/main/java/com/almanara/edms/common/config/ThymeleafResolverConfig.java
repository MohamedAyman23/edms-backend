package com.almanara.edms.common.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.templateresolver.StringTemplateResolver;

@Configuration
public class ThymeleafResolverConfig {

    @Bean
    public StringTemplateResolver stringTemplateResolver() {
        StringTemplateResolver resolver = new StringTemplateResolver();
        resolver.setTemplateMode("HTML");
        resolver.setCacheable(false); // Set to true in production for performance
        return resolver;
    }

    @Bean(name = "stringTemplateEngine")
    public TemplateEngine stringTemplateEngine(StringTemplateResolver stringTemplateResolver) {
        TemplateEngine engine = new TemplateEngine();
        engine.setTemplateResolver(stringTemplateResolver);
        return engine;
    }
}