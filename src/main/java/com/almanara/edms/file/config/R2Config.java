package com.almanara.edms.file.config;

import java.net.URI;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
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