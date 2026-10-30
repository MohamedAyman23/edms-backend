package com.almanara.edms.file.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import org.junit.jupiter.api.Test;

import com.almanara.edms.file.config.R2StorageProperties;

import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/**
 * Spec 015 FR-F08 (D15-06): a presigned document URL asks the store to answer with the derived name and type. Signs
 * offline with dummy credentials; whether Cloudflare R2 or an S3 mock honours the overrides is not checked here (U4).
 */
class PresignedDownloadUrlTest {

    private static final S3Presigner PRESIGNER = S3Presigner.builder()
            .region(Region.US_EAST_1)
            .endpointOverride(java.net.URI.create("https://example.r2.cloudflarestorage.com"))
            .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("key", "secret")))
            .build();

    @Test
    void theSignedUrlCarriesTheResponseOverrides() {
        String url = r2().generatePresignedDownloadUrl("generated/excel/N1_0f3c.xlsx", Duration.ofMinutes(5),
                "CI-202610-00001.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

        String decoded = URLDecoder.decode(url, StandardCharsets.UTF_8);
        assertThat(decoded).contains("response-content-disposition=attachment; filename=\"CI-202610-00001.xlsx\"")
                .contains("response-content-type=application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
                .contains("generated/excel/N1_0f3c.xlsx");
    }

    @Test
    void thePlainPresignedUrlIsUnchanged() {
        String url = r2().generatePresignedUrl("generated/excel/N1_0f3c.xlsx", Duration.ofMinutes(5));

        assertThat(url).doesNotContain("response-content-disposition").doesNotContain("response-content-type");
    }

    @Test
    void localStorageFallsBackToItsPlainUrl() {
        LocalFileStorageService local = new LocalFileStorageService(System.getProperty("java.io.tmpdir"));

        assertThat(local.generatePresignedDownloadUrl("generated/pdf/a.pdf", Duration.ofMinutes(5), "N1.pdf",
                "application/pdf")).isEqualTo(local.generatePresignedUrl("generated/pdf/a.pdf", Duration.ofMinutes(5)));
    }

    private static R2FileStorageService r2() {
        R2StorageProperties properties = new R2StorageProperties();
        properties.setBucketName("bucket");
        return new R2FileStorageService(mock(S3Client.class), PRESIGNER, properties);
    }
}
