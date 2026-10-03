# Tasks: Create an order together with a new customer (audit B8)

**Input**: `specs/001-fix-order-new-customer/spec.md`, `plan.md`
**Scope**: one user story (US1, P1). No setup or foundational phase is needed; there is no schema, dependency or
service change. No optional artifacts.

**Validation behavior to implement and prove** (all in `order`):

| Operation | `order.customerId` | Everything else |
|---|---|---|
| `POST /api/v1/orders/with-customer` (new customer) | optional, ignored | existing validation still enforced |
| `POST /api/v1/orders` (existing customer) | required | existing validation still enforced |
| `PUT /api/v1/orders/{id}` | required | existing validation still enforced |

## Phase 3: User Story 1 - Create an order and its new customer in one request (P1)

**Goal**: a valid new-customer request with no customer ID in the order part is accepted; create and update keep
requiring it.
**Independent test**: the three new test classes below pass, and `POST /with-customer` without `order.customerId`
returns 201.

### Production changes

- [x] T001 [US1] In `src/main/java/com/almanara/edms/order/dto/OrderRequest.java` add a nested marker interface
  `CustomerRequired` and change `@NotNull UUID customerId` to `@NotNull(groups = CustomerRequired.class) UUID
  customerId`. Leave every other component and constraint in the default group unchanged.
- [x] T002 [US1] In `src/main/java/com/almanara/edms/order/controller/OrderController.java` replace `@Valid` with
  `@Validated({Default.class, OrderRequest.CustomerRequired.class})` on the `create` and `update` request-body
  parameters only (add the imports). Leave `createWithCustomer` on `@Valid` (default group). Do not edit
  `OrderService.java` or any other file.

### Tests (new files; depend on T001-T002)

- [x] T003 [P] [US1] Create `src/test/java/com/almanara/edms/order/dto/OrderRequestValidationTest.java` (Jakarta
  `Validator`, no Spring): a null `customerId` has no violation in the default group and exactly one violation with
  `CustomerRequired`; a null `orderType` still violates the default group; an oversized `notes` still violates it.
- [x] T004 [P] [US1] Create `src/test/java/com/almanara/edms/order/controller/OrderControllerCustomerIdValidationTest.java`
  (standalone MockMvc, mocked `OrderService`, same setup as `OrderControllerRoutingTest`):
  `POST /api/v1/orders/with-customer` without `order.customerId` returns 201;
  the same request with no `order` part, or with a null `order.orderType`, returns 400;
  `POST /api/v1/orders` without `customerId` returns 400 and with it returns 201;
  `PUT /api/v1/orders/{id}` without `customerId` returns 400 and with it returns 200.
- [x] T005 [P] [US1] Create `src/test/java/com/almanara/edms/order/service/OrderServiceCreateWithCustomerTest.java`
  (mocks only): call `createWithCustomer` with an unrelated `order.customerId`; assert the saved order's customer is
  the newly saved `Customer` and `customerRepository.findById` is never called.

### Verification

- [x] T006 [US1] From the repo root run only the focused tests
  (`mvn -q test -Dtest=OrderRequestValidationTest,OrderControllerCustomerIdValidationTest,OrderServiceCreateWithCustomerTest,OrderControllerRoutingTest,OrderServiceUpdateTest`),
  then `mvn -DskipTests compile`, check `target/classes` for "Unresolved compilation", and run `git diff --check`.
- [x] T007 [US1] Run `git status --short` and confirm only the five B8 files changed or are new
  (`OrderRequest.java`, `OrderController.java` and the three tests); `OrderService.java`, `OrderRepository.java` and
  every other pre-existing working-tree change must be untouched. Stage nothing without being asked.

## Dependencies and execution order

T001 → T002 → (T003, T004, T005 in parallel) → T006 → T007. MVP = all of US1 (it is the only story).
