package com.almanara.edms.notifyparty;

import com.almanara.edms.notifyparty.dto.NotifyPartyRequest;
import com.almanara.edms.notifyparty.dto.NotifyPartyResponse;
import com.almanara.edms.common.dto.PageResponse;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.common.web.AbstractCrudController;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/**
 * REST controller for NotifyParty endpoints.
 */
@RestController
@RequestMapping("/api/v1/notify-parties")
@RequiredArgsConstructor
public class NotifyPartyController extends AbstractCrudController<UUID, NotifyPartyResponse, NotifyPartyRequest> {

    private final NotifyPartyService service;

    @Override
    protected AbstractCrudService<?, UUID, NotifyPartyResponse, NotifyPartyRequest> service() {
        return service;
    }

    @Override
    @GetMapping
    @PreAuthorize("hasAuthority('NOTIFY_PARTY_READ')")
    public ResponseEntity<PageResponse<NotifyPartyResponse>> list(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return super.list(filter, search, pageable);
    }

    @Override
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('NOTIFY_PARTY_READ')")
    public ResponseEntity<NotifyPartyResponse> getById(@PathVariable UUID id) {
        return super.getById(id);
    }

    @Override
    @PostMapping
    @PreAuthorize("hasAuthority('NOTIFY_PARTY_CREATE')")
    public ResponseEntity<NotifyPartyResponse> create(@Valid @RequestBody NotifyPartyRequest request) {
        return super.create(request);
    }

    @Override
    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('NOTIFY_PARTY_UPDATE')")
    public ResponseEntity<NotifyPartyResponse> update(@PathVariable UUID id,
            @Valid @RequestBody NotifyPartyRequest request) {
        return super.update(id, request);
    }

    @Override
    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('NOTIFY_PARTY_DELETE')")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        return super.delete(id);
    }

    @Override
    @GetMapping("/deleted")
    @PreAuthorize("hasAuthority('NOTIFY_PARTY_VIEW_DELETED')")
    public ResponseEntity<PageResponse<NotifyPartyResponse>> listDeleted(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return super.listDeleted(filter, search, pageable);
    }

    @Override
    @DeleteMapping("/{id}/purge")
    @PreAuthorize("hasAuthority('NOTIFY_PARTY_PURGE')")
    public ResponseEntity<Void> purge(@PathVariable UUID id) {
        return super.purge(id);
    }
}