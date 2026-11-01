package com.almanara.edms.file.config;

import java.net.URI;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.awscore.retry.AwsRetryStrategy;
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration;
import software.amazon.awssdk.http.apache5.Apache5HttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

@Configuration
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name = "app.file-storage.provider", havingValue = "r2", matchIfMissing = true)
public class R2Config {

        @Bean
        public S3Client r2Client(R2StorageProperties properties) {
                AwsBasicCredentials credentials = AwsBasicCredentials.create(
                                properties.getAccessKey(),
                                properties.getSecretKey());

                S3Configuration serviceConfig = S3Configuration.builder()
                                .pathStyleAccessEnabled(properties.isPathStyleAccess())
                                .build();

                return S3Client.builder()
                                .endpointOverride(URI.create(properties.getEndpoint()))
                                .region(Region.of(properties.getRegion()))
                                .serviceConfiguration(serviceConfig)
                                .credentialsProvider(StaticCredentialsProvider.create(credentials))
                                .httpClientBuilder(Apache5HttpClient.builder()
                                                .connectionTimeout(properties.getConnectionTimeout())
                                                .socketTimeout(properties.getSocketTimeout()))
                                .overrideConfiguration(overrideConfiguration(properties))
                                .build();
        }

        /**
         * H1: every R2 call is bounded. One attempt may take at most {@code api-call-attempt-timeout}; the SDK's
         * standard retry strategy (backoff with jitter, retryable errors only) makes at most {@code max-attempts}
         * attempts, and {@code api-call-timeout} caps the whole call, retries and backoff included. Uploads, downloads,
         * deletes and existence checks all go through this client.
         */
        static ClientOverrideConfiguration overrideConfiguration(R2StorageProperties properties) {
                return ClientOverrideConfiguration.builder()
                                .apiCallAttemptTimeout(properties.getApiCallAttemptTimeout())
                                .apiCallTimeout(properties.getApiCallTimeout())
                                .retryStrategy(AwsRetryStrategy.standardRetryStrategy().toBuilder()
                                                .maxAttempts(properties.getMaxAttempts())
                                                .build())
                                .build();
        }

        /**
         * Previously R2FileStorageService called S3Presigner.create() directly,
         * which resolves credentials/region/endpoint via AWS defaults and never
         * saw R2StorageProperties at all — presigned URLs were being signed
         * against AWS S3's default endpoint, not R2. This bean mirrors r2Client's
         * configuration exactly, so presigning actually targets R2 with the
         * correct credentials. Also fixes the performance cost of rebuilding a
         * presigner (and re-resolving credentials) on every single call — this
         * is now a singleton, same lifecycle as r2Client.
         */
        @Bean
        public S3Presigner r2Presigner(R2StorageProperties properties) {
                AwsBasicCredentials credentials = AwsBasicCredentials.create(
                                properties.getAccessKey(),
                                properties.getSecretKey());

                S3Configuration serviceConfig = S3Configuration.builder()
                                .pathStyleAccessEnabled(properties.isPathStyleAccess())
                                .build();

                return S3Presigner.builder()
                                .endpointOverride(URI.create(properties.getEndpoint()))
                                .region(Region.of(properties.getRegion()))
                                .serviceConfiguration(serviceConfig)
                                .credentialsProvider(StaticCredentialsProvider.create(credentials))
                                .build();
        }
}