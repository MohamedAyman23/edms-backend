package com.almanara.edms.shipment.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.containertype.ContainerTypeRepository;
import com.almanara.edms.file.dto.FileUploadResponse;
import com.almanara.edms.file.service.FileStorageService;
import com.almanara.edms.shipment.dto.ContainerRequest;
import com.almanara.edms.shipment.dto.ContainerResponse;
import com.almanara.edms.shipment.dto.GovernmentFileRequest;
import com.almanara.edms.shipment.dto.GovernmentFileResponse;
import com.almanara.edms.shipment.entity.Container;
import com.almanara.edms.shipment.entity.GovernmentFile;
import com.almanara.edms.shipment.entity.Shipment;
import com.almanara.edms.shipment.mapper.ContainerMapper;
import com.almanara.edms.shipment.mapper.GovernmentFileMapper;
import com.almanara.edms.shipment.repository.ContainerRepository;
import com.almanara.edms.shipment.repository.GovernmentFileRepository;
import com.almanara.edms.shipment.repository.ShipmentRepository;
import com.almanara.edms.shipment.service.GovernmentFileStorageCleanupService.UploadIntent;

/**
 * BR-014: ShipmentResponse embeds containers and government files and is cached ("shipment", "shipmentList"), so
 * every container / government-file write that the controllers expose must evict both caches. The real services run
 * behind a caching proxy with mocked repositories.
 */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = ShipmentChildWriteCacheEvictionTest.Config.class)
class ShipmentChildWriteCacheEvictionTest {

    private static final UUID ID = UUID.randomUUID();

    @Configuration
    @EnableCaching(proxyTargetClass = true)
    static class Config {
        @Bean
        CacheManager cacheManager() {
            return new ConcurrentMapCacheManager("shipment", "shipmentList");
        }

        @Bean
        ContainerRepository containerRepository() {
            return mock(ContainerRepository.class);
        }

        @Bean
        GovernmentFileRepository governmentFileRepository() {
            return mock(GovernmentFileRepository.class);
        }

        @Bean
        ShipmentRepository shipmentRepository() {
            return mock(ShipmentRepository.class);
        }

        @Bean
        FileStorageService fileStorageService() {
            return mock(FileStorageService.class);
        }

        @Bean
        ContainerMapper containerMapper() {
            return mock(ContainerMapper.class);
        }

        @Bean
        GovernmentFileMapper governmentFileMapper() {
            return mock(GovernmentFileMapper.class);
        }

        @Bean
        ContainerService containerService(ContainerRepository repo, ContainerMapper mapper,
                ShipmentRepository shipments) {
            return new ContainerService(repo, mapper, shipments, mock(ContainerTypeRepository.class));
        }

        @Bean
        GovernmentFileStorageCleanupService governmentFileStorageCleanupService() {
            GovernmentFileStorageCleanupService cleanups = mock(GovernmentFileStorageCleanupService.class);
            when(cleanups.record(any(), any(), any(), any())).thenAnswer(i -> UUID.randomUUID());
            when(cleanups.recordUploadIntent(any(), any())).thenAnswer(i -> new UploadIntent(UUID.randomUUID(),
                    Instant.now().plusSeconds(300)));
            return cleanups;
        }

        @Bean
        GovernmentFileService governmentFileService(GovernmentFileRepository repo, GovernmentFileMapper mapper,
                ShipmentRepository shipments, FileStorageService storage, GovernmentFileStorageCleanupService cleanups) {
            return new GovernmentFileService(repo, mapper, shipments, storage, cleanups,
                    mock(GovernmentFileStorageCleanupWorker.class), mock(AuditLogService.class),
                    mock(PlatformTransactionManager.class));
        }
    }

    @Autowired CacheManager caches;
    @Autowired ContainerService containers;
    @Autowired GovernmentFileService govFiles;
    @Autowired ContainerRepository containerRepo;
    @Autowired GovernmentFileRepository govFileRepo;
    @Autowired ShipmentRepository shipmentRepo;
    @Autowired FileStorageService storage;
    @Autowired ContainerMapper containerMapper;
    @Autowired GovernmentFileMapper govFileMapper;

    /** Upload and purge register transaction callbacks (GF-01, durable cleanup); the services here run without a database. */
    @BeforeEach
    void startSynchronization() {
        TransactionSynchronizationManager.initSynchronization();
    }

    @AfterEach
    void clearSynchronization() {
        TransactionSynchronizationManager.clearSynchronization();
    }

    @BeforeEach
    void seedCaches() {
        caches.getCache("shipment").put(ID, "stale shipment");
        caches.getCache("shipmentList").put("page-1", "stale list");

        Container container = new Container();
        container.setActive(true);
        when(containerRepo.findById(any())).thenReturn(Optional.of(container));
        when(containerRepo.save(any())).thenAnswer(i -> i.getArgument(0));

        Shipment shipment = new Shipment();
        shipment.setId(ID);
        shipment.setActive(true);
        GovernmentFile file = new GovernmentFile();
        file.setActive(true);
        file.setStorageKey("k");
        file.setShipment(shipment);
        when(govFileRepo.findById(any())).thenReturn(Optional.of(file));
        when(govFileRepo.save(any())).thenAnswer(i -> i.getArgument(0));
        GovernmentFile deleted = new GovernmentFile();
        deleted.setActive(false);
        deleted.setStorageKey("k");
        deleted.setShipment(shipment);
        deleted.setCreatedAt(Instant.EPOCH);
        when(govFileRepo.findDeletedById(any())).thenReturn(Optional.of(deleted));
        when(govFileRepo.findByIdForUpdate(any())).thenReturn(Optional.of(file));
        doAnswer(i -> {
            GovernmentFile saved = i.getArgument(0);
            saved.setId(UUID.randomUUID());
            return saved;
        }).when(govFileRepo).saveAndFlush(any());
        when(shipmentRepo.findById(any())).thenReturn(Optional.of(shipment));
        when(shipmentRepo.findByIdForUpdate(any())).thenReturn(Optional.of(shipment));
        when(containerMapper.toEntity(any())).thenReturn(new Container());
        when(containerMapper.toResponse(any())).thenReturn(mock(ContainerResponse.class));
        when(govFileMapper.toResponse(any())).thenReturn(mock(GovernmentFileResponse.class));
    }

    private void assertBothEvicted() {
        assertThat(caches.getCache("shipment").get(ID)).as("shipment cache").isNull();
        assertThat(caches.getCache("shipmentList").get("page-1")).as("shipmentList cache").isNull();
    }

    @Test
    void containerCreateEvicts() {
        containers.create(mock(ContainerRequest.class));
        assertBothEvicted();
    }

    @Test
    void containerUpdateEvicts() {
        containers.update(ID, mock(ContainerRequest.class));
        assertBothEvicted();
    }

    @Test
    void containerDeleteEvicts() {
        containers.delete(ID);
        assertBothEvicted();
    }

    @Test
    void containerPurgeEvicts() {
        Container inactive = new Container();
        inactive.setActive(false);
        when(containerRepo.findById(any())).thenReturn(Optional.of(inactive));
        containers.purge(ID);
        assertBothEvicted();
    }

    @Test
    void governmentFileUploadEvicts() throws IOException {
        MultipartFile file = mock(MultipartFile.class);
        when(file.getOriginalFilename()).thenReturn("a.pdf");
        when(file.getContentType()).thenReturn("application/pdf");
        when(storage.newStorageKey(any(), any())).thenReturn("k");
        when(storage.uploadFileToKey(any(), any())).thenReturn(mock(FileUploadResponse.class));
        govFiles.uploadFile(ID, file, "d");
        assertBothEvicted();
    }

    @Test
    void governmentFileUpdateEvicts() {
        govFiles.update(ID, new GovernmentFileRequest("renamed.pdf", "PDF", "d"));
        assertBothEvicted();
    }

    @Test
    void governmentFileDeleteEvicts() {
        govFiles.delete(ID);
        assertBothEvicted();
    }

    @Test
    void governmentFilePurgeEvicts() {
        GovernmentFile inactive = new GovernmentFile();
        inactive.setId(ID);
        inactive.setActive(false);
        inactive.setStorageKey("k");
        inactive.setShipment(shipmentRepo.findById(ID).orElseThrow());
        when(govFileRepo.findById(any())).thenReturn(Optional.of(inactive));
        // L7: the id-only purge locks the row like the shipment-scoped one
        when(govFileRepo.findByIdForUpdate(any())).thenReturn(Optional.of(inactive));
        govFiles.purge(ID);
        assertBothEvicted();
    }

    // E2E-F13: the controller calls the shipment-scoped variants, which carry their own eviction.

    @Test
    void governmentFileScopedUpdateEvicts() {
        govFiles.update(ID, ID, new GovernmentFileRequest("renamed.pdf", "PDF", "d"));
        assertBothEvicted();
    }

    @Test
    void governmentFileScopedDeleteEvicts() {
        govFiles.delete(ID, ID);
        assertBothEvicted();
    }

    @Test
    void governmentFileScopedPurgeEvicts() {
        GovernmentFile inactive = new GovernmentFile();
        inactive.setId(ID);
        inactive.setActive(false);
        inactive.setStorageKey("k");
        inactive.setShipment(shipmentRepo.findById(ID).orElseThrow());
        inactive.setCreatedAt(Instant.EPOCH);
        when(govFileRepo.findById(any())).thenReturn(Optional.of(inactive));
        when(govFileRepo.findByIdForUpdate(any())).thenReturn(Optional.of(inactive));
        govFiles.purge(ID, ID);
        assertBothEvicted();
    }
}
