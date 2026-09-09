package com.almanara.edms.customer;

import java.time.Year;
import java.time.YearMonth;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import com.almanara.edms.order.dto.CustomerOrderSummaryResponse;
import com.almanara.edms.order.dto.OrderPageResponse;
import com.almanara.edms.order.repository.CustomerOrderSummaryProjection;
import com.almanara.edms.order.repository.OrderRepository;
import com.almanara.edms.common.dto.PageResponse;
import com.almanara.edms.common.exception.DuplicateResourceException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.common.service.SequenceNumberService;
import com.almanara.edms.customer.dto.CustomerRequest;
import com.almanara.edms.customer.dto.CustomerResponse;
import com.almanara.edms.customer.dto.CustomerWithStatisticsResponse;
import com.almanara.edms.customer.entity.Customer;
import com.almanara.edms.customer.repository.CustomerRepository;
import com.almanara.edms.customer.repository.CustomerWithStatisticsProjection;
import com.almanara.edms.document.selection.DocumentSelectionRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Service for managing Customer entities.
 * Audit logging is handled centrally by AuditAspect – no manual audit calls
 * needed.
 *
 * <p>
 * Key design decisions:
 * <ul>
 * <li><b>Customer Code:</b> unique across ALL records (active + inactive) –
 * never reused.</li>
 * <li><b>Email / Phone:</b> unique only among ACTIVE records – allows reuse
 * after soft‑delete.</li>
 * <li><b>Code generation:</b> format CUST-YY-MM-X_XX, sequence per month, never
 * resets.</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CustomerService extends AbstractCrudService<Customer, UUID, CustomerResponse, CustomerRequest> {

    private final CustomerRepository repository;
    private final CustomerMapper mapper;
    private final DocumentSelectionRepository documentSelectionRepository;
    private final SequenceNumberService sequenceNumberService;
    private final OrderRepository orderRepository;

    // ==================== BASE CLASS OVERRIDES ====================

    @Override
    protected BaseRepository<Customer, UUID> repository() {
        return repository;
    }

    @Override
    protected CustomerMapper mapper() {
        return mapper;
    }

    @Override
    protected String entityName() {
        return "Customer";
    }

    @Override
    protected Set<String> filterableFields() {
        return Set.of("customerCode", "country", "email", "preferredCurrency");
    }

    @Override
    protected Set<String> searchableFields() {
        return Set.of("customerCode", "companyName", "email", "contactPerson");
    }

    @Override
    protected Set<String> sortableFields() {
        return Set.of("customerCode", "companyName", "country", "email", "preferredCurrency",
                "createdAt", "updatedAt");
    }

    // ==================== REFERENCE GUARD (shared by delete() and purge())
    // ====================

    /**
     * Prevents deletion/purge if:
     * - The customer has active shipments, OR
     * - The customer is referenced in a non‑completed document.
     * Completed statuses (ISSUED, ARCHIVED) do not block deletion.
     */
    @Override
    protected boolean isReferencedElsewhere(UUID id) {
        List<String> completedStatuses = List.of("ISSUED", "ARCHIVED");
        return repository.hasActiveShipments(id)
                || documentSelectionRepository.existsInNonCompletedDocument("customers", id, completedStatuses);
    }

    @Override
    protected String referencedElsewhereMessage(UUID id) {
        return "Cannot delete or purge customer – it has active shipments or is referenced in a draft/pending/approved document. "
                +
                "Archive or reassign those records first.";
    }

    // ==================== CODE GENERATION ====================

    /**
     * Generates a customer code in the format: CUST-YY-MM-X_XX
     * where YY = last two digits of year, MM = month, X XX = 3‑digit sequence per
     * month.
     *
     * <p>
     * The sequence is stored in the sequence_numbers table with key
     * "customer_YYMM".
     * It only increments, never decrements or resets, so numbers are never reused.
     */
    private String generateCustomerCode() {
        int year = Year.now().getValue() % 100; // last two digits, e.g., 26
        int month = YearMonth.now().getMonthValue(); // 1-12
        String yearMonth = String.format("%02d%02d", year, month); // e.g., "2608"
        long seq = sequenceNumberService.getNextSequenceForKey("customer_" + yearMonth);
        return String.format("CUST-%02d-%02d-%03d", year, month, seq);
    }

    // ==================== UNIQUENESS VALIDATIONS ====================

    /**
     * Validates that the customer code is unique across ALL records (active +
     * inactive).
     * This prevents reuse of a code after soft‑delete.
     */
    private void validateCustomerCodeUniqueness(String customerCode, UUID excludeId) {
        if (customerCode == null || customerCode.isBlank())
            return;

        if (excludeId == null) {
            // Create: check if any record (active or inactive) has this code
            if (repository.existsByCustomerCode(customerCode)) {
                throw new DuplicateResourceException("Customer code already exists: " + customerCode);
            }
        } else {
            // Update: check if any OTHER record (active or inactive) has this code
            repository.findByCustomerCode(customerCode)
                    .filter(existing -> !existing.getId().equals(excludeId))
                    .ifPresent(existing -> {
                        throw new DuplicateResourceException("Customer code already exists: " + customerCode);
                    });
        }
    }

    /**
     * Validates that the email is unique only among ACTIVE customers.
     * Inactive (soft‑deleted) records are ignored, allowing email reuse.
     */
    private void validateEmailUniqueness(String email, UUID excludeId) {
        if (email == null || email.isBlank())
            return;

        if (excludeId == null) {
            // Create: check if an ACTIVE customer has this email
            if (repository.existsByEmailAndActiveTrue(email)) {
                throw new DuplicateResourceException("Email already exists: " + email);
            }
        } else {
            // Update: check if an ACTIVE customer OTHER than this one has this email
            repository.findByEmail(email)
                    .filter(customer -> customer.isActive() && !customer.getId().equals(excludeId))
                    .ifPresent(existing -> {
                        throw new DuplicateResourceException("Email already exists: " + email);
                    });
        }
    }

    /**
     * Validates that the phone number is unique only among ACTIVE customers.
     * Inactive (soft‑deleted) records are ignored, allowing phone reuse.
     */
    private void validatePhoneUniqueness(String phone, UUID excludeId) {
        if (phone == null || phone.isBlank())
            return;

        if (excludeId == null) {
            // Create: check if an ACTIVE customer has this phone
            if (repository.existsByPhoneAndActiveTrue(phone)) {
                throw new DuplicateResourceException("Phone number already exists: " + phone);
            }
        } else {
            // Update: check if an ACTIVE customer OTHER than this one has this phone
            repository.findByPhone(phone)
                    .filter(customer -> customer.isActive() && !customer.getId().equals(excludeId))
                    .ifPresent(existing -> {
                        throw new DuplicateResourceException("Phone number already exists: " + phone);
                    });
        }
    }

    // ==================== CREATE ====================

    @Override
    @Transactional
    public CustomerResponse create(CustomerRequest request) {
        log.debug("Creating new customer: {}", request.companyName());

        if (request.companyName() == null || request.companyName().isBlank()) {
            throw new IllegalArgumentException("Company name is required");
        }

        validateEmailUniqueness(request.email(), null);
        validatePhoneUniqueness(request.phone(), null);

        // Auto‑generate code if not provided
        String customerCode = request.customerCode();
        if (customerCode == null || customerCode.isBlank()) {
            customerCode = generateCustomerCode();
            log.debug("Auto-generated customer code: {}", customerCode);
        }

        // Validate uniqueness
        validateCustomerCodeUniqueness(customerCode, null);

        Customer customer = mapper.toEntity(request);
        customer.setCustomerCode(customerCode);

        Customer saved = repository.save(customer);
        log.info("Customer created successfully: {} ({})", saved.getCompanyName(), saved.getCustomerCode());

        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    // ==================== UPDATE ====================

    @Override
    @Transactional
    public CustomerResponse update(UUID id, CustomerRequest request) {
        log.debug("Updating customer: {}", id);

        Customer existing = getOrThrow(id);

        String newCode = request.customerCode();
        if (newCode != null && !newCode.isBlank() && !newCode.equals(existing.getCustomerCode())) {
            validateCustomerCodeUniqueness(newCode, id);
            existing.setCustomerCode(newCode);
        }

        String newEmail = request.email();
        if (newEmail != null && !newEmail.isBlank() && !newEmail.equals(existing.getEmail())) {
            validateEmailUniqueness(newEmail, id);
        }

        String newPhone = request.phone();
        if (newPhone != null && !newPhone.isBlank() && !newPhone.equals(existing.getPhone())) {
            validatePhoneUniqueness(newPhone, id);
        }

        mapper.updateEntityFromRequest(request, existing);

        Customer saved = repository.save(existing);
        log.info("Customer updated successfully: {} ({})", saved.getCompanyName(), saved.getCustomerCode());

        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    // ==================== DELETE (soft‑delete) ====================

    @Override
    @Transactional
    public void delete(UUID id) {
        log.debug("Soft-deleting customer: {}", id);
        Customer customer = getOrThrow(id);
        super.delete(id); // calls isReferencedElsewhere() automatically, then sets active=false
        log.info("Customer soft-deleted successfully: {} ({})", customer.getCompanyName(), customer.getCustomerCode());
    }

    // ==================== CUSTOM BUSINESS METHODS ====================

    @Transactional(readOnly = true)
    public CustomerResponse findByCustomerCode(String customerCode) {
        Customer customer = repository.findByCustomerCode(customerCode)
                .orElseThrow(() -> new ResourceNotFoundException("Customer not found with code: " + customerCode));
        return mapper.toResponse(customer);
    }

    @Transactional(readOnly = true)
    public CustomerResponse findByEmail(String email) {
        Customer customer = repository.findByEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("Customer not found with email: " + email));
        return mapper.toResponse(customer);
    }

    @Transactional(readOnly = true)
    public boolean existsByCustomerCode(String customerCode) {
        return repository.existsByCustomerCode(customerCode);
    }

    @Transactional(readOnly = true)
    public boolean existsByEmail(String email) {
        return repository.existsByEmailAndActiveTrue(email);
    }

    /**
     * Get all orders for a specific customer.
     *
     * @param customerId the ID of the customer
     * @param pageable   the pagination information
     * @return a page of orders for the customer
     */
    @Transactional(readOnly = true)
    public OrderPageResponse getCustomerOrders(UUID customerId, Pageable pageable) {

        if (!repository.existsById(customerId)) {
            throw new ResourceNotFoundException(
                    "Customer not found: " + customerId);
        }

        Page<CustomerOrderSummaryProjection> page = orderRepository.findCustomerOrderSummaries(
                customerId,
                pageable);

        Page<CustomerOrderSummaryResponse> response = page.map(projection -> new CustomerOrderSummaryResponse(
                projection.getId(),
                projection.getOrderNumber(),
                projection.getOrderType(),
                projection.getStatus(),
                projection.getCurrency(),
                projection.getTotalAmount(),
                projection.getOrderedAt()));

        return OrderPageResponse.from(response);
    }

    /**
     * Find all customers with their order statistics.
     *
     * @param pageable the pagination information
     * @return a page of customers with their order statistics
     */
    @Transactional(readOnly = true)
    public PageResponse<CustomerWithStatisticsResponse> findAllWithStatistics(Pageable pageable) {

        Page<CustomerWithStatisticsProjection> page = repository.findAllWithStatistics(pageable);

        Page<CustomerWithStatisticsResponse> response = page.map(projection -> new CustomerWithStatisticsResponse(
                projection.getId(),
                projection.getCustomerCode(),
                projection.getCompanyName(),
                projection.getCountry(),
                projection.getCity(),
                projection.getEmail(),
                projection.getPhone(),
                projection.getPreferredCurrency(),
                projection.getTotalOrders(),
                projection.getTotalOrderValue(),
                projection.getCreatedAt(),
                projection.getUpdatedAt()));

        return PageResponse.from(response);
    }
}