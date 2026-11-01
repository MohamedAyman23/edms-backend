package com.almanara.edms.email.config;

import com.azure.identity.ClientSecretCredential;
import com.azure.identity.ClientSecretCredentialBuilder;
import com.microsoft.graph.core.requests.GraphClientFactory;
import com.microsoft.graph.serviceclient.GraphServiceClient;
import com.microsoft.kiota.authentication.AzureIdentityAuthenticationProvider;
import okhttp3.OkHttpClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

@Configuration
public class GraphConfig {

    @Value("${microsoft.graph.tenant-id}")
    private String tenantId;

    @Value("${microsoft.graph.client-id}")
    private String clientId;

    @Value("${microsoft.graph.client-secret}")
    private String clientSecret;

    /**
     * The Graph client runs on an HTTP client with explicit timeouts, so a hung provider call cannot hold a delivery
     * worker (and its PROCESSING lease) indefinitely. The call timeout bounds one whole send including the SDK's own
     * retries.
     */
    @Bean
    public GraphServiceClient graphServiceClient(
            @Value("${app.email.graph.connect-timeout:10s}") Duration connectTimeout,
            @Value("${app.email.graph.read-timeout:60s}") Duration readTimeout,
            @Value("${app.email.graph.write-timeout:60s}") Duration writeTimeout,
            @Value("${app.email.graph.call-timeout:90s}") Duration callTimeout) {
        ClientSecretCredential credential = new ClientSecretCredentialBuilder()
                .tenantId(tenantId)
                .clientId(clientId)
                .clientSecret(clientSecret)
                .build();

        String[] scopes = new String[]{"https://graph.microsoft.com/.default"};
        // The SDK's default client (retry, redirect, compression handlers) with our timeouts on top.
        OkHttpClient httpClient = GraphClientFactory.create()
                .connectTimeout(connectTimeout)
                .readTimeout(readTimeout)
                .writeTimeout(writeTimeout)
                .callTimeout(callTimeout)
                .build();
        // The access token is only ever attached to requests for the Graph host
        return new GraphServiceClient(new AzureIdentityAuthenticationProvider(credential,
                new String[] { "graph.microsoft.com" }, scopes),
                httpClient);
    }
}