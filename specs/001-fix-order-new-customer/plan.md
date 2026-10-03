# Implementation Plan: Create an order together with a new customer (audit B8)

**Branch**: N/A (no branch created) | **Date**: 2026-10-03 | **Spec**: [spec.md](./spec.md)

## Summary

`POST /api/v1/orders/with-customer` validates its nested `order` as an `OrderRequest`, whose `customerId` is
`@NotNull`, so a request for a brand-new customer is rejected. The service already ignores that field. Fix: make
the `customerId` requirement apply only where it is really needed (create-for-existing-customer and update) with a
Bean Validation group, instead of changing the DTO shape or the service.

## Assumption validation (against current code)

| Spec assumption | Result |
|---|---|
| A customer ID in the order part is ignored (already how the order is linked to the new customer) | **Valid.** `OrderService.createWithCustomer` (committed and working-tree versions) saves the new `Customer` and builds the order from it; `OrderRequest.customerId` is read only by `create` and `update`. |
| Existing-customer create and update must keep requiring `customerId` | **Valid, and it constrains the fix.** `create` relies on the controller's `@NotNull` (it would call `findById(null)` otherwise); `update` also null-checks in the service. Dropping `@NotNull` globally would break create. |

No assumption is invalid.

## Technical Context

Java 21, Spring Boot 4.1, Jakarta Bean Validation. Tests: JUnit 5, Mockito, standalone MockMvc (no Spring context,
no Testcontainers). No schema, migration, permission or response change. Constraints: keep the request/response JSON
shapes and every other order behavior unchanged.

## Constitution Check

- I Modular Boundaries: change stays inside `order`; no new dependency. PASS
- III Security: `@PreAuthorize` untouched; invalid input still returns 400, not 500. PASS
- VI Testing: regression tests that fail on the current code (below). PASS
- VII Minimal Change: no DTO split, no service change, no refactor. PASS
- II / IV / V: not affected (no migration, counter, time or document-engine change). N/A

## Root cause

`CreateOrderWithCustomerRequest.order` is `@Valid OrderRequest`, which cascades `@NotNull customerId`. The same
`OrderRequest` is shared by create, update and the new-customer flow, but only the first two need a customer ID.

## Fix (implementation-ready)

1. `OrderRequest`: declare a nested marker interface (e.g. `CustomerRequired`) and change
   `@NotNull UUID customerId` to `@NotNull(groups = CustomerRequired.class) UUID customerId`. Everything else in the
   record stays in the default group.
2. `OrderController`: on the `create` and `update` parameters replace `@Valid` with
   `@Validated({Default.class, OrderRequest.CustomerRequired.class})`, so they still reject a missing `customerId`.
   `createWithCustomer` keeps `@Valid` (default group), so the nested order no longer requires `customerId` while
   all its other constraints still apply.

Not changed: `OrderService`, `CreateOrderWithCustomerRequest`, mappers, repositories, security, any other module.
`OrderService.java` has unrelated uncommitted edits, so leaving it untouched also avoids a mixed-file commit.

## Test strategy (regression coverage)

- `OrderRequestValidationTest` (Jakarta `Validator`): a null `customerId` has no violation in the default group and
  one violation with `CustomerRequired`; a null `orderType` still violates the default group.
- `OrderControllerCustomerIdValidationTest` (standalone MockMvc, mocked `OrderService`):
  - `POST /api/v1/orders/with-customer` without `order.customerId` returns 201 (fails on the current code: 400);
  - the same request without an `order` part, or with an invalid order field, returns 400;
  - `POST /api/v1/orders` and `PUT /api/v1/orders/{id}` without `customerId` return 400, and with it succeed.
- `OrderServiceCreateWithCustomerTest` (mocks): with an unrelated `order.customerId` supplied, the saved order
  belongs to the newly created customer and `customerRepository.findById` is never called (assumption 1 of the spec).
- Nothing else is run; no database is needed.

## Project Structure

Documentation: `specs/001-fix-order-new-customer/{spec.md, plan.md}`. `research.md`, `data-model.md`, `contracts/`
and `quickstart.md` are not created: there is nothing to research, no data model change and no new interface.

Source: `src/main/java/com/almanara/edms/order/dto/OrderRequest.java`,
`src/main/java/com/almanara/edms/order/controller/OrderController.java`.
Tests (new): `src/test/java/com/almanara/edms/order/dto/OrderRequestValidationTest.java`,
`src/test/java/com/almanara/edms/order/controller/OrderControllerCustomerIdValidationTest.java`,
`src/test/java/com/almanara/edms/order/service/OrderServiceCreateWithCustomerTest.java`.
