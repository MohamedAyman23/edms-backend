package com.almanara.edms.document.selection;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import com.almanara.edms.document.engine.dto.SelectionRequest;
import com.almanara.edms.document.engine.service.DataFetcherService;
import com.almanara.edms.document.generated.GeneratedDocumentRepository;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.selection.dto.DocumentSelectionRequest;
import com.almanara.edms.document.selection.entity.DocumentSelection;

/** E1: oversized selections are rejected at save time, before any delete or save. */
class DocumentSelectionRowLimitTest {

    private final DocumentSelectionRepository repository = mock(DocumentSelectionRepository.class);
    private final DocumentSelectionMapper mapper = mock(DocumentSelectionMapper.class);
    private final GeneratedDocumentRepository documents = mock(GeneratedDocumentRepository.class);
    private final DataFetcherService fetcher = spy(new DataFetcherService());
    private final DocumentSelectionService service = new DocumentSelectionService(repository, mapper, documents,
            fetcher, new DocumentDataAccess(fetcher, repository, org.mockito.Mockito.mock(com.almanara.edms.document.generated.GeneratedDocumentRepository.class), org.mockito.Mockito.mock(com.almanara.edms.document.engine.service.DocumentDataResolver.class)));
    private final UUID docId = UUID.randomUUID();
    private final UUID row = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(fetcher, "maxSelectedRows", 3);
        doNothing().when(fetcher).validateFieldNames(any(), any());
        when(documents.findById(docId)).thenReturn(Optional.of(new GeneratedDocument()));
        when(documents.existsById(docId)).thenReturn(true);
        when(mapper.toEntity(any())).thenReturn(new DocumentSelection());
        when(repository.saveAll(any())).thenAnswer(inv -> inv.getArgument(0));
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("alice", null,
                List.of(new SimpleGrantedAuthority("CUSTOMER_READ"))));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private DocumentSelectionRequest request(int rows) {
        return new DocumentSelectionRequest(docId, "customers", Collections.nCopies(rows, row), List.of("name"));
    }

    private List<SelectionRequest> requests(int rows) {
        return List.of(new SelectionRequest("customers", Collections.nCopies(rows, row), List.of("name")));
    }

    @Test
    void createRejectsMoreRowsThanTheLimitAndSavesNothing() {
        assertThatThrownBy(() -> service.create(request(4))).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Too many rows");

        verify(repository, never()).save(any());
    }

    @Test
    void updateRejectsMoreRowsThanTheLimitAndSavesNothing() {
        assertThatThrownBy(() -> service.update(UUID.randomUUID(), request(4)))
                .isInstanceOf(IllegalArgumentException.class);

        verify(repository, never()).save(any());
    }

    @Test
    void saveSelectionsFromRequestsRejectsDuplicatesOverTheLimitBeforeAnyDelete() {
        // a single id repeated: every occurrence counts
        assertThatThrownBy(() -> service.saveSelectionsFromRequests(docId, requests(4)))
                .isInstanceOf(IllegalArgumentException.class);

        verify(repository, never()).deleteByGeneratedDocumentId(any());
        verify(repository, never()).saveAll(any());
    }

    @Test
    void batchSaveRejectsMoreRowsThanTheLimitBeforeAnyDelete() {
        assertThatThrownBy(() -> service.saveSelections(docId, List.of(request(4))))
                .isInstanceOf(IllegalArgumentException.class);

        verify(repository, never()).deleteByGeneratedDocumentId(any());
        verify(repository, never()).saveAll(any());
    }

    @Test
    void selectionsAtTheLimitStillWork() {
        service.create(request(3));
        service.saveSelectionsFromRequests(docId, requests(3));
        service.saveSelections(docId, List.of(request(3)));

        verify(repository).save(any());
        verify(repository, org.mockito.Mockito.times(2)).saveAll(any());
    }
}
