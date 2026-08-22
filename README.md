# Almanara EDMS — Master Data CRUD + Search/Sort/Filter Layer

This is a Spring Boot **modular monolith** implementing full CRUD plus
search, filtering, sorting and pagination for every Master Data entity in
the Almanara EDMS spec. It's built to be extended, not a toy demo — real
migrations, real validation, real pagination, a real (whitelisted) dynamic
filter engine.

## What's here

**`common/`** — the shared framework every module builds on:
- `BaseEntity` — id, audit fields (`createdAt/By`, `updatedAt/By`), optimistic
  locking (`@Version`), soft-delete (`active`)
- `GenericSpecificationBuilder` — turns `?filter=field:op:value&search=text`
  into a type-safe JPA `Specification`. Every field name is checked against a
  **per-entity whitelist** before it touches the Criteria API — there is no
  path from a query string to raw SQL, and no way to filter/sort on a field
  a service hasn't explicitly exposed (this satisfies spec §12's security
  requirement).
- `AbstractCrudService` — list (filter+search+sort+paginate), get, create,
  update, soft-delete. Concrete services only declare their repository,
  mapper, and field whitelists.
- `AbstractCrudController` — the matching REST layer. Concrete controllers
  override each method purely to attach the right `@PreAuthorize` permission
  (e.g. `CUSTOMER_READ`, `CUSTOMER_CREATE`) per spec §18/§19.
- `GlobalExceptionHandler` — consistent `ApiError` responses for 404/409/400/403/500.

**24 Master Data modules**, each with entity, Flyway migration, request/response
DTOs (records + Bean Validation), MapStruct mapper, repository, service,
controller: Company, Customer, Supplier, Consignee, NotifyParty, Product,
ProductSpecification, PackingType, UnitOfMeasure, Country, Port, Currency,
Incoterm, PaymentTerm, ShippingTerm, ContainerType, ShippingLine,
FreightForwarder, CustomsBroker, InspectionCompany, CertificateType, Bank,
ShippingMarkTemplate, StandardClause.

`generate_master_data.py` is the generator that produced them — it's kept in
the repo root so you can add a 25th entity by adding one dict to `MODULES`
and re-running it, rather than hand-writing six files per table.

## Example API usage

```
GET /api/v1/customers?filter=country:eq:Egypt&filter=preferredCurrency:eq:USD
    &search=acme&sort=companyName,asc&page=0&size=20
```

- `filter=field:op:value` — repeatable. Ops: `eq,ne,gt,gte,lt,lte,like,in`
  (`in` takes comma-separated values).
- `search=` — free-text `ILIKE` OR-matched across that resource's whitelisted
  searchable columns.
- Standard Spring `page`, `size`, `sort` (sort fields are also whitelisted).

Every list/filter field is indexed in its module's Flyway migration.

## Running it

```
docker compose up -d postgres redis rabbitmq   # not included yet, see below
mvn spring-boot:run
```

You'll need a `docker-compose.yml` for Postgres/Redis/RabbitMQ and a
`.env`/env vars for `DB_HOST`, `DB_USER`, `DB_PASSWORD`, `JWT_SECRET` etc.
(see `application.yml`) — say the word and I'll generate that next.

## Deliberately NOT in this pass

To keep this reviewable, these were left out — each is a distinct subsystem
per the spec (§35 open items), not an oversight:

- **JWT authentication filter** — `SecurityConfig` enables `@PreAuthorize`
  and locks `/api/**` behind `authenticated()`, but there's no token parser
  yet, so every request is currently rejected as anonymous (safe default).
- **Roles & Permissions module** (users, roles, permission assignment) —
  the permission *strings* (`CUSTOMER_READ`, etc.) are already used on every
  controller; the module that issues them to users isn't built yet.
- **Document Engine** (Document Type, Document Template, the dynamic
  TABLE→ROW→COLUMN builder, numbering, PDF generation) — this is the biggest
  remaining piece and deserves its own pass; it depends on a Field Registry
  that in turn depends on this Master Data layer existing, which is why it
  made sense to do this first.
- **Audit log module**, **Redis caching of reference data**, **RabbitMQ
  async jobs** — plumbed into `pom.xml`/`application.yml` but no code yet.

## Assumptions made (flagged per spec's "don't invent requirements" rule)

- Company, Customer, Supplier etc. get full CRUD even though Company is
  conceptually closer to a singleton — easy to restrict to one row later.
- `Port.portType` is stored as a validated string (`SEA/AIR/LAND`), not a
  real JPA enum type, to keep the generic mapper simple — trivial to upgrade.
- Soft-delete (`is_active`) is used everywhere rather than hard delete,
  since generated documents must be able to reference historical Master
  Data (spec doesn't explicitly say this — flagging it as a judgment call).
