package com.almanara.edms.finance.expensecategory.controller;

import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.almanara.edms.common.dto.PageResponse;
import com.almanara.edms.common.web.AbstractCrudController;
import com.almanara.edms.finance.expensecategory.dto.ExpenseCategoryRequest;
import com.almanara.edms.finance.expensecategory.dto.ExpenseCategoryResponse;
import com.almanara.edms.finance.expensecategory.service.ExpenseCategoryService;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/v1/expense-categories")
@RequiredArgsConstructor
public class ExpenseCategoryController
        extends AbstractCrudController<UUID, ExpenseCategoryResponse, ExpenseCategoryRequest> {

    private final ExpenseCategoryService service;

    @Override
    protected ExpenseCategoryService service() {
        return service;
    }

    @Override
    @GetMapping
    @PreAuthorize("hasAuthority('EXPENSE_CATEGORY_READ')")
    public ResponseEntity<PageResponse<ExpenseCategoryResponse>> list(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return super.list(filter, search, pageable);
    }

    @Override
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('EXPENSE_CATEGORY_READ')")
    public ResponseEntity<ExpenseCategoryResponse> getById(@PathVariable UUID id) {
        return super.getById(id);
    }

    @Override
    @PostMapping
    @PreAuthorize("hasAuthority('EXPENSE_CATEGORY_CREATE')")
    public ResponseEntity<ExpenseCategoryResponse> create(
            @Valid @RequestBody ExpenseCategoryRequest request) {
        return super.create(request);
    }

    @Override
    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('EXPENSE_CATEGORY_UPDATE')")
    public ResponseEntity<ExpenseCategoryResponse> update(
            @PathVariable UUID id,
            @Valid @RequestBody ExpenseCategoryRequest request) {
        return super.update(id, request);
    }

    @Override
    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('EXPENSE_CATEGORY_DELETE')")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        return super.delete(id);
    }

    @Override
    @GetMapping("/deleted")
    @PreAuthorize("hasAuthority('EXPENSE_CATEGORY_VIEW_DELETED')")
    public ResponseEntity<PageResponse<ExpenseCategoryResponse>> listDeleted(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return super.listDeleted(filter, search, pageable);
    }

    @Override
    @DeleteMapping("/{id}/purge")
    @PreAuthorize("hasAuthority('EXPENSE_CATEGORY_PURGE')")
    public ResponseEntity<Void> purge(@PathVariable UUID id) {
        return super.purge(id);
    }
}