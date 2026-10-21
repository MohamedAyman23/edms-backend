package com.almanara.edms.file.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.almanara.edms.file.config.R2StorageProperties;
import com.almanara.edms.file.exception.StorageObjectNotFoundException;

import software.amazon.awssdk.awscore.exception.AwsErrorDetails;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/**
 * E2E-F12: both storage implementations report a missing object as {@link StorageObjectNotFoundException} (permanent
 * for document generation); any other download failure stays a plain RuntimeException (retried). The existence check
 * used by template publishing answers false only for a missing object and propagates any other storage error.
 */
class StorageObjectNotFoundTest {

    @TempDir
    Path root;

    @Test
    void localStorageReportsAMissingObject() {
        LocalFileStorageService storage = new LocalFileStorageService(root.toString());

        assertThatThrownBy(() -> storage.downloadFile("templates/excel/missing.xlsx"))
                .isInstanceOf(StorageObjectNotFoundException.class)
                .hasMessage("File not found: templates/excel/missing.xlsx");
    }

    @Test
    void r2ReportsANoSuchKeyAsAMissingObject() {
        S3Client client = mock(S3Client.class);
        when(client.getObjectAsBytes(any(GetObjectRequest.class)))
                .thenThrow(NoSuchKeyException.builder().message("no such key").build());

        assertThatThrownBy(() -> r2(client).downloadFile("templates/excel/missing.xlsx"))
                .isInstanceOf(StorageObjectNotFoundException.class);
    }

    @Test
    void r2KeepsAnyOtherFailureRetryable() {
        S3Client client = mock(S3Client.class);
        when(client.getObjectAsBytes(any(GetObjectRequest.class))).thenThrow(S3Exception.builder()
                .statusCode(503).awsErrorDetails(AwsErrorDetails.builder().errorMessage("slow down").build()).build());

        assertThatThrownBy(() -> r2(client).downloadFile("templates/excel/x.xlsx"))
                .isNotInstanceOf(StorageObjectNotFoundException.class)
                .hasMessageStartingWith("File download failed");
    }

    @Test
    void r2ExistenceCheckReportsAMissingKeyAsAbsent() {
        S3Client client = mock(S3Client.class);
        when(client.headObject(any(HeadObjectRequest.class)))
                .thenThrow(NoSuchKeyException.builder().message("no such key").build())
                .thenThrow(S3Exception.builder().statusCode(404).build());

        assertThat(r2(client).fileExists("templates/excel/missing.xlsx")).isFalse();
        assertThat(r2(client).fileExists("templates/excel/missing.xlsx")).isFalse();
    }

    /** Review R20: an outage or a credentials error is not "the file is missing" (publish would answer 409). */
    @Test
    void r2ExistenceCheckPropagatesAnyOtherStorageError() {
        S3Client client = mock(S3Client.class);
        when(client.headObject(any(HeadObjectRequest.class)))
                .thenThrow(S3Exception.builder().statusCode(503).build())
                .thenThrow(S3Exception.builder().statusCode(403).build());

        assertThatThrownBy(() -> r2(client).fileExists("templates/excel/x.xlsx"))
                .hasMessageStartingWith("File existence check failed");
        assertThatThrownBy(() -> r2(client).fileExists("templates/excel/x.xlsx"))
                .hasMessageStartingWith("File existence check failed");
    }

    private static R2FileStorageService r2(S3Client client) {
        R2StorageProperties properties = new R2StorageProperties();
        properties.setBucketName("bucket");
        return new R2FileStorageService(client, mock(S3Presigner.class), properties);
    }
}
