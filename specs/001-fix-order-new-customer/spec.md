# Feature Specification: Create an order together with a new customer (audit B8)

**Feature Branch**: N/A (no branch created)

**Created**: 2026-10-03

**Status**: Draft

**Input**: User description: "B8: POST /api/v1/orders/with-customer (create order together with a NEW customer) wrongly requires an existing-customer ID in the nested order payload."

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Create an order and its new customer in one request (Priority: P1)

A sales user enters a brand-new customer and that customer's first order in one step. The request carries the
new customer's details and the order's details, and nothing identifies an existing customer, because none exists
yet. Today the order part still demands a customer ID, so the request is rejected (or the caller must invent one).

**Why this priority**: This is the whole purpose of the "with customer" operation; as it stands it cannot be used
as intended. It is the only change B8 needs.

**Independent Test**: Submit a valid new-customer payload plus a valid order payload with no customer ID anywhere
in the order part; verify one customer and one order, linked to each other, are created.

**Acceptance Scenarios**:

1. **Given** a valid new customer and a valid order that has no customer ID, **When** the user creates them
   together, **Then** both are created and the order belongs to the new customer.
2. **Given** the same request but the order part also carries some customer ID, **When** submitted, **Then** that
   ID does not choose or change the customer: the order belongs to the newly created customer.
3. **Given** a valid customer part but an invalid order part (for example no order type), **When** submitted,
   **Then** the request is rejected and no customer and no order are saved.

### Edge Cases

- The customer part or the order part is missing entirely: still rejected as invalid.
- Invalid customer fields (for example no company name) or invalid order fields: still rejected, as today.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: The create-order-with-new-customer operation MUST accept an order part that contains no customer ID.
- **FR-002**: The order MUST be linked to the customer created in the same request; a customer ID supplied in the
  order part MUST NOT select or override that customer.
- **FR-003**: The customer and the order MUST still be saved together or not at all.
- **FR-004**: All other validation of the customer part and the order part (required fields, sizes, order type,
  items, currency and money rules) MUST be unchanged.
- **FR-005**: Creating an order for an existing customer, and updating an order, MUST keep requiring a customer ID;
  the permissions, request/response shapes and every other behavior of the order API MUST be unchanged.

### Key Entities

- **Customer**: the new customer created by the request.
- **Order**: the order created for that customer, with its items.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: A valid new-customer request with no customer ID in the order part is accepted and creates exactly
  one customer and one linked order.
- **SC-002**: A request for an existing customer, and an order update, that omit the customer ID are still rejected.
- **SC-003**: After any rejected or failed request, zero new customers and zero new orders exist.

## Assumptions and Scope

- Only the operation that creates an order together with a new customer changes; no new endpoint, field or
  permission is added.
- A customer ID supplied in the order part of this operation is ignored, which matches how the operation already
  links the order to the new customer.
- **Out of scope**: customer duplicate or uniqueness checks, order totals, rounding and currency rules, order
  update behavior, order number generation, response shape, and the other audit findings.
