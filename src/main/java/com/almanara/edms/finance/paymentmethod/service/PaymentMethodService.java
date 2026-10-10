package com.almanara.edms.finance.paymentmethod.service;

import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.almanara.edms.common.exception.ConflictException;
import com.almanara.edms.common.exception.BadRequestException;
import com.almanara.edms.common.exception.DuplicateResourceException;
import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.common.service.SequenceNumberService;
import com.almanara.edms.finance.paymentmethod.dto.PaymentMethodRequest;
import com.almanara.edms.finance.paymentmethod.dto.PaymentMethodResponse;
import com.almanara.edms.finance.paymentmethod.entity.PaymentMethod;
import com.almanara.edms.finance.paymentmethod.mapper.PaymentMethodMapper;
import com.almanara.edms.finance.paymentmethod.repository.PaymentMethodRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentMethodService
        extends AbstractCrudService<PaymentMethod, UUID, PaymentMethodResponse, PaymentMethodRequest> {

    private static final String CODE_SEQUENCE_KEY = "payment_method_code";
    private static final String CODE_PREFIX = "PAYM-";

    private final PaymentMethodRepository repository;
    private final PaymentMethodMapper mapper;
    private final SequenceNumberService sequenceNumberService;

    // ==================== AbstractCrudService hooks ====================

    @Override
    protected BaseRepository<PaymentMethod, UUID> repository() {
        return repository;
    }

    @Override
    protected PaymentMethodMapper mapper() {
        return mapper;
    }

    @Override
    protected String entityName() {
        return "PaymentMethod";
    }

    @Override
    protected Set<String> filterableFields() {
        return Set.of("code", "name", "requiresReference");
    }

    @Override
    protected Set<String> searchableFields() {
        return Set.of("code", "name", "description");
    }

    @Override
    protected Set<String> sortableFields() {
        return Set.of("code", "name", "sortOrder", "createdAt", "updatedAt");
    }

    // ==================== Create ====================

    @Override
    @Transactional
    public PaymentMethodResponse create(PaymentMethodRequest request) {
        String code = resolveCodeForCreate(request.code());

        PaymentMethod entity = mapper.toEntity(request);
        entity.setCode(code);
        if (entity.getSortOrder() == null) {
            entity.setSortOrder(resolveNextSortOrder());
        }
        if (request.sortOrder() != null && request.sortOrder() < 0) {
            throw new BadRequestException("sortOrder cannot be negative: " + request.sortOrder());
        }

        PaymentMethod saved = repository.save(entity);
        log.info("Payment method created: code={}, name={}", saved.getCode(), saved.getName());
        return mapper.toResponse(saved);
    }

    // ==================== Update ====================

    /**
     * Updates the specified payment method with the provided request data.
     *
     * Code is IMMUTABLE — enforced declaratively by PaymentMethodMapper.
     *
     * sortOrder is not required in the request. If it comes back null after
     * mapping — whether because the request omitted it, or because this row
     * predates sortOrder being populated — it's assigned the next available
     * slot instead of being persisted as null, which previously violated the
     * NOT NULL constraint on payment_methods.sort_order.
     */
    @Override
    @Transactional
    public PaymentMethodResponse update(UUID id, PaymentMethodRequest request) {
        PaymentMethod existing = getOrThrow(id);
        mapper.updateEntityFromRequest(request, existing);
        if (existing.getSortOrder() == null) {
            existing.setSortOrder(resolveNextSortOrder());
            log.warn("Payment method {} had a null sortOrder after update mapping — assigned next available order {}",
                    id, existing.getSortOrder());
        }
        PaymentMethod saved = repository.save(existing);
        log.info("Payment method updated: code={}, name={}", saved.getCode(), saved.getName());
        return mapper.toResponse(saved);
    }

    // ==================== Code resolution ====================

    private String resolveCodeForCreate(String providedCode) {
        if (providedCode != null && !providedCode.isBlank()) {
            String trimmed = providedCode.trim();
            if (repository.existsByCode(trimmed)) {
                throw new DuplicateResourceException("Payment method code already exists: " + trimmed);
            }
            return trimmed;
        }

        for (int attempt = 0; attempt < 10; attempt++) {
            long seq = sequenceNumberService.getNextSequenceForKey(CODE_SEQUENCE_KEY);
            String generated = String.format("%s%03d", CODE_PREFIX, seq);
            if (!repository.existsByCode(generated)) {
                return generated;
            }
            log.warn("Generated code {} already exists — retrying with next sequence value", generated);
        }
        throw new ConflictException(
                "Could not generate a unique payment method code after 10 attempts. "
                        + "Consider changing the code prefix or migrating colliding rows.");
    }

    // ==================== Sort order resolution ====================

    /**
     * Resolves the next sortOrder slot as (current max + 1), or 0 if no rows
     * exist yet — same starting point as the previous fixed-0 default, just
     * extended to keep incrementing instead of colliding at 0 every time.
     *
     * Uses a plain findAll() rather than a dedicated repository query since
     * PaymentMethodRepository's full interface wasn't available to add one
     * to — fine for a small reference table like payment methods. If a
     * MAX(sortOrder) query already exists (or gets added) on
     * PaymentMethodRepository, prefer that instead.
     *
     * Not race-safe under concurrent creates/updates (two requests could
     * compute the same "next" value), same as any read-then-write default.
     * Since sortOrder only affects display ordering rather than uniqueness,
     * a collision isn't destructive — unlike resolveCodeForCreate's retry
     * loop above, which guards a value that must be unique.
     */
    private int resolveNextSortOrder() {
        Integer max = repository.findMaxSortOrder();
        return max == null ? 0 : max + 1;
    }
}