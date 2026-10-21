# API catalogue

Generated on 2026-10-19 from the working tree (branch `main`, HEAD `cc32464` plus uncommitted work) by reading the source and by migrating a disposable Testcontainers PostgreSQL 16 database to V32 (the deployed chain). Regenerate rather than hand-edit; status legend in [the documentation index](../DOCUMENTATION-INDEX.md#status-legend).

**395 endpoints** in 34 modules, all under `/api/v1` (status **verified implemented**: extracted from the controllers, with the `@PreAuthorize` expression each one declares). Every authenticated request carries `Authorization: Bearer <access token>`; `/api/v1/auth/**`, `/actuator/health`, `/v3/api-docs/**` and `/swagger-ui/**` are public (`SecurityConfig`; Swagger and API docs are disabled in the `prod` profile). `/actuator/prometheus` and `/actuator/info` need `SYSTEM_METRICS_READ`.

Conventions shared by every CRUD resource (`AbstractCrudController`): `GET` list is paged (`page`, `size`, default 20, `sort`), filtered with repeated `filter=field:op:value` (operations `EQUALS`, `NOT_EQUALS`, `GREATER_THAN`, `GREATER_THAN_OR_EQUAL`, `LESS_THAN`, `LESS_THAN_OR_EQUAL`, `LIKE`, `IN`; only fields on each service's whitelist) and searched with `search=`; `DELETE /{id}` is a soft delete (`is_active = false`); `GET /deleted` lists soft-deleted rows; `DELETE /{id}/purge` removes a soft-deleted row permanently. Errors use one body shape, `ApiError {timestamp, status, error, message, path, details[]}` (see the SRS, section 9).

> **Authority not seeded (gap DOC-GAP-01):** an authority marked ⚠ is referenced by the endpoint but is not among the 268 permissions the migrations seed, so no seeded role (not even ADMINISTRATOR) can call it until an administrator creates and grants a permission of exactly that name.

| Module | Endpoints |
|---|---|
| [Audit log](#audit) | 3 |
| [Banks](#bank) | 8 |
| [Certificate types](#certificatetype) | 7 |
| [Company profile](#company) | 8 |
| [Consignees](#consignee) | 7 |
| [Container types](#containertype) | 7 |
| [Countries](#country) | 7 |
| [Currencies](#currency) | 7 |
| [Customers](#customer) | 9 |
| [Customs brokers](#customsbroker) | 7 |
| [Documents (types, numbering, templates, generation, selections, signatures, bulk)](#document) | 83 |
| [Email](#email) | 10 |
| [Finance](#finance) | 21 |
| [Freight forwarders](#freightforwarder) | 7 |
| [HR](#hr) | 22 |
| [Incoterms](#incoterm) | 7 |
| [Inspection companies](#inspectioncompany) | 7 |
| [Notify parties](#notifyparty) | 7 |
| [Orders](#order) | 9 |
| [Packing types](#packingtype) | 7 |
| [Payment terms](#paymentterm) | 7 |
| [Ports](#port) | 7 |
| [Products](#product) | 7 |
| [Product specifications](#productspec) | 7 |
| [Reporting](#reporting) | 3 |
| [Security (auth, users, roles, permissions)](#security) | 32 |
| [System settings](#settings) | 8 |
| [Shipments (incl. containers, government files, Spec 011 selection and custom values)](#shipment) | 32 |
| [Shipping lines](#shippingline) | 7 |
| [Shipping marks](#shippingmark) | 7 |
| [Shipping terms](#shippingterm) | 7 |
| [Standard clauses](#standardclause) | 7 |
| [Suppliers](#supplier) | 7 |
| [Units of measure](#unitofmeasure) | 7 |

## audit

Audit log.

| Method | Path | Authority | Handler (file:line of the Java method declaration) |
|---|---|---|---|
| GET | `/api/v1/audit-logs` | `AUDIT_READ` | `AuditLogController.list` (src/main/java/com/almanara/edms/audit/controller/AuditLogController.java:29) |
| GET | `/api/v1/audit-logs/entity/{entityType}/{entityId}` | `AUDIT_READ` | `AuditLogController.getByEntity` (src/main/java/com/almanara/edms/audit/controller/AuditLogController.java:44) |
| GET | `/api/v1/audit-logs/{id}` | `AUDIT_READ` | `AuditLogController.getById` (src/main/java/com/almanara/edms/audit/controller/AuditLogController.java:37) |

## bank

Banks.

| Method | Path | Authority | Handler (file:line of the Java method declaration) |
|---|---|---|---|
| GET | `/api/v1/banks` | `BANK_READ` | `BankController.list` (src/main/java/com/almanara/edms/bank/BankController.java:45) |
| POST | `/api/v1/banks` | `BANK_CREATE` | `BankController.create` (src/main/java/com/almanara/edms/bank/BankController.java:62) |
| GET | `/api/v1/banks/deleted` | `BANK_VIEW_DELETED` | `BankController.listDeleted` (src/main/java/com/almanara/edms/bank/BankController.java:83) |
| DELETE | `/api/v1/banks/{id}` | `BANK_DELETE` | `BankController.delete` (src/main/java/com/almanara/edms/bank/BankController.java:76) |
| GET | `/api/v1/banks/{id}` | `BANK_READ` | `BankController.getById` (src/main/java/com/almanara/edms/bank/BankController.java:55) |
| PUT | `/api/v1/banks/{id}` | `BANK_UPDATE` | `BankController.update` (src/main/java/com/almanara/edms/bank/BankController.java:69) |
| PATCH | `/api/v1/banks/{id}/primary` | `BANK_UPDATE` | `BankController.setAsPrimary` (src/main/java/com/almanara/edms/bank/BankController.java:106) |
| DELETE | `/api/v1/banks/{id}/purge` | `BANK_PURGE` | `BankController.purge` (src/main/java/com/almanara/edms/bank/BankController.java:93) |

## certificatetype

Certificate types.

| Method | Path | Authority | Handler (file:line of the Java method declaration) |
|---|---|---|---|
| GET | `/api/v1/certificate-types` | `CERTIFICATE_TYPE_READ` | `CertificateTypeController.list` (src/main/java/com/almanara/edms/certificatetype/CertificateTypeController.java:35) |
| POST | `/api/v1/certificate-types` | `CERTIFICATE_TYPE_CREATE` | `CertificateTypeController.create` (src/main/java/com/almanara/edms/certificatetype/CertificateTypeController.java:52) |
| GET | `/api/v1/certificate-types/deleted` | `CERTIFICATE_TYPE_VIEW_DELETED` | `CertificateTypeController.listDeleted` (src/main/java/com/almanara/edms/certificatetype/CertificateTypeController.java:75) |
| DELETE | `/api/v1/certificate-types/{id}` | `CERTIFICATE_TYPE_DELETE` | `CertificateTypeController.delete` (src/main/java/com/almanara/edms/certificatetype/CertificateTypeController.java:67) |
| GET | `/api/v1/certificate-types/{id}` | `CERTIFICATE_TYPE_READ` | `CertificateTypeController.getById` (src/main/java/com/almanara/edms/certificatetype/CertificateTypeController.java:45) |
| PUT | `/api/v1/certificate-types/{id}` | `CERTIFICATE_TYPE_UPDATE` | `CertificateTypeController.update` (src/main/java/com/almanara/edms/certificatetype/CertificateTypeController.java:59) |
| DELETE | `/api/v1/certificate-types/{id}/purge` | `CERTIFICATE_TYPE_PURGE` | `CertificateTypeController.purge` (src/main/java/com/almanara/edms/certificatetype/CertificateTypeController.java:85) |

## company

Company profile.

| Method | Path | Authority | Handler (file:line of the Java method declaration) |
|---|---|---|---|
| GET | `/api/v1/companies` | `COMPANY_READ` | `CompanyController.list` (src/main/java/com/almanara/edms/company/CompanyController.java:34) |
| POST | `/api/v1/companies` | `COMPANY_CREATE` | `CompanyController.create` (src/main/java/com/almanara/edms/company/CompanyController.java:51) |
| GET | `/api/v1/companies/active` | `COMPANY_READ` | `CompanyController.getActive` (src/main/java/com/almanara/edms/company/CompanyController.java:93) |
| GET | `/api/v1/companies/deleted` | `COMPANY_VIEW_DELETED` | `CompanyController.listDeleted` (src/main/java/com/almanara/edms/company/CompanyController.java:72) |
| DELETE | `/api/v1/companies/{id}` | `COMPANY_DELETE` | `CompanyController.delete` (src/main/java/com/almanara/edms/company/CompanyController.java:65) |
| GET | `/api/v1/companies/{id}` | `COMPANY_READ` | `CompanyController.getById` (src/main/java/com/almanara/edms/company/CompanyController.java:44) |
| PUT | `/api/v1/companies/{id}` | `COMPANY_UPDATE` | `CompanyController.update` (src/main/java/com/almanara/edms/company/CompanyController.java:58) |
| DELETE | `/api/v1/companies/{id}/purge` | `COMPANY_PURGE` | `CompanyController.purge` (src/main/java/com/almanara/edms/company/CompanyController.java:82) |

## consignee

Consignees.

| Method | Path | Authority | Handler (file:line of the Java method declaration) |
|---|---|---|---|
| GET | `/api/v1/consignees` | `CONSIGNEE_READ` | `ConsigneeController.list` (src/main/java/com/almanara/edms/consignee/ConsigneeController.java:44) |
| POST | `/api/v1/consignees` | `CONSIGNEE_CREATE` | `ConsigneeController.create` (src/main/java/com/almanara/edms/consignee/ConsigneeController.java:61) |
| GET | `/api/v1/consignees/deleted` | `CONSIGNEE_VIEW_DELETED` | `ConsigneeController.listDeleted` (src/main/java/com/almanara/edms/consignee/ConsigneeController.java:83) |
| DELETE | `/api/v1/consignees/{id}` | `CONSIGNEE_DELETE` | `ConsigneeController.delete` (src/main/java/com/almanara/edms/consignee/ConsigneeController.java:76) |
| GET | `/api/v1/consignees/{id}` | `CONSIGNEE_READ` | `ConsigneeController.getById` (src/main/java/com/almanara/edms/consignee/ConsigneeController.java:54) |
| PUT | `/api/v1/consignees/{id}` | `CONSIGNEE_UPDATE` | `ConsigneeController.update` (src/main/java/com/almanara/edms/consignee/ConsigneeController.java:68) |
| DELETE | `/api/v1/consignees/{id}/purge` | `CONSIGNEE_PURGE` | `ConsigneeController.purge` (src/main/java/com/almanara/edms/consignee/ConsigneeController.java:93) |

## containertype

Container types.

| Method | Path | Authority | Handler (file:line of the Java method declaration) |
|---|---|---|---|
| GET | `/api/v1/container-types` | `CONTAINER_TYPE_READ` | `ContainerTypeController.list` (src/main/java/com/almanara/edms/containertype/ContainerTypeController.java:34) |
| POST | `/api/v1/container-types` | `CONTAINER_TYPE_CREATE` | `ContainerTypeController.create` (src/main/java/com/almanara/edms/containertype/ContainerTypeController.java:51) |
| GET | `/api/v1/container-types/deleted` | `CONTAINER_TYPE_VIEW_DELETED` | `ContainerTypeController.listDeleted` (src/main/java/com/almanara/edms/containertype/ContainerTypeController.java:73) |
| DELETE | `/api/v1/container-types/{id}` | `CONTAINER_TYPE_DELETE` | `ContainerTypeController.delete` (src/main/java/com/almanara/edms/containertype/ContainerTypeController.java:66) |
| GET | `/api/v1/container-types/{id}` | `CONTAINER_TYPE_READ` | `ContainerTypeController.getById` (src/main/java/com/almanara/edms/containertype/ContainerTypeController.java:44) |
| PUT | `/api/v1/container-types/{id}` | `CONTAINER_TYPE_UPDATE` | `ContainerTypeController.update` (src/main/java/com/almanara/edms/containertype/ContainerTypeController.java:58) |
| DELETE | `/api/v1/container-types/{id}/purge` | `CONTAINER_TYPE_PURGE` | `ContainerTypeController.purge` (src/main/java/com/almanara/edms/containertype/ContainerTypeController.java:83) |

## country

Countries.

| Method | Path | Authority | Handler (file:line of the Java method declaration) |
|---|---|---|---|
| GET | `/api/v1/countries` | `COUNTRY_READ` | `CountryController.list` (src/main/java/com/almanara/edms/country/CountryController.java:34) |
| POST | `/api/v1/countries` | `COUNTRY_CREATE` | `CountryController.create` (src/main/java/com/almanara/edms/country/CountryController.java:51) |
| GET | `/api/v1/countries/deleted` | `COUNTRY_VIEW_DELETED` | `CountryController.listDeleted` (src/main/java/com/almanara/edms/country/CountryController.java:72) |
| DELETE | `/api/v1/countries/{id}` | `COUNTRY_DELETE` | `CountryController.delete` (src/main/java/com/almanara/edms/country/CountryController.java:65) |
| GET | `/api/v1/countries/{id}` | `COUNTRY_READ` | `CountryController.getById` (src/main/java/com/almanara/edms/country/CountryController.java:44) |
| PUT | `/api/v1/countries/{id}` | `COUNTRY_UPDATE` | `CountryController.update` (src/main/java/com/almanara/edms/country/CountryController.java:58) |
| DELETE | `/api/v1/countries/{id}/purge` | `COUNTRY_PURGE` | `CountryController.purge` (src/main/java/com/almanara/edms/country/CountryController.java:82) |

## currency

Currencies.

| Method | Path | Authority | Handler (file:line of the Java method declaration) |
|---|---|---|---|
| GET | `/api/v1/currencies` | `CURRENCY_READ` | `CurrencyController.list` (src/main/java/com/almanara/edms/currency/CurrencyController.java:34) |
| POST | `/api/v1/currencies` | `CURRENCY_CREATE` | `CurrencyController.create` (src/main/java/com/almanara/edms/currency/CurrencyController.java:51) |
| GET | `/api/v1/currencies/deleted` | `CURRENCY_VIEW_DELETED` | `CurrencyController.listDeleted` (src/main/java/com/almanara/edms/currency/CurrencyController.java:72) |
| DELETE | `/api/v1/currencies/{id}` | `CURRENCY_DELETE` | `CurrencyController.delete` (src/main/java/com/almanara/edms/currency/CurrencyController.java:65) |
| GET | `/api/v1/currencies/{id}` | `CURRENCY_READ` | `CurrencyController.getById` (src/main/java/com/almanara/edms/currency/CurrencyController.java:44) |
| PUT | `/api/v1/currencies/{id}` | `CURRENCY_UPDATE` | `CurrencyController.update` (src/main/java/com/almanara/edms/currency/CurrencyController.java:58) |
| DELETE | `/api/v1/currencies/{id}/purge` | `CURRENCY_PURGE` | `CurrencyController.purge` (src/main/java/com/almanara/edms/currency/CurrencyController.java:82) |

## customer

Customers.

| Method | Path | Authority | Handler (file:line of the Java method declaration) |
|---|---|---|---|
| GET | `/api/v1/customers` | `CUSTOMER_READ` | `CustomerController.list` (src/main/java/com/almanara/edms/customer/CustomerController.java:38) |
| POST | `/api/v1/customers` | `CUSTOMER_CREATE` | `CustomerController.create` (src/main/java/com/almanara/edms/customer/CustomerController.java:55) |
| GET | `/api/v1/customers/deleted` | `CUSTOMER_VIEW_DELETED` | `CustomerController.listDeleted` (src/main/java/com/almanara/edms/customer/CustomerController.java:86) |
| GET | `/api/v1/customers/with-totals` | `CUSTOMER_READ` | `CustomerController.listWithStatistics` (src/main/java/com/almanara/edms/customer/CustomerController.java:116) |
| DELETE | `/api/v1/customers/{id}` | `CUSTOMER_DELETE` | `CustomerController.delete` (src/main/java/com/almanara/edms/customer/CustomerController.java:74) |
| GET | `/api/v1/customers/{id}` | `CUSTOMER_READ` | `CustomerController.getById` (src/main/java/com/almanara/edms/customer/CustomerController.java:47) |
| PUT | `/api/v1/customers/{id}` | `CUSTOMER_UPDATE` | `CustomerController.update` (src/main/java/com/almanara/edms/customer/CustomerController.java:67) |
| GET | `/api/v1/customers/{id}/orders` | `CUSTOMER_READ` | `CustomerController.getCustomerOrders` (src/main/java/com/almanara/edms/customer/CustomerController.java:103) |
| DELETE | `/api/v1/customers/{id}/purge` | `CUSTOMER_PURGE` | `CustomerController.purge` (src/main/java/com/almanara/edms/customer/CustomerController.java:95) |

## customsbroker

Customs brokers.

| Method | Path | Authority | Handler (file:line of the Java method declaration) |
|---|---|---|---|
| GET | `/api/v1/customs-brokers` | `CUSTOMS_BROKER_READ` | `CustomsBrokerController.list` (src/main/java/com/almanara/edms/customsbroker/CustomsBrokerController.java:34) |
| POST | `/api/v1/customs-brokers` | `CUSTOMS_BROKER_CREATE` | `CustomsBrokerController.create` (src/main/java/com/almanara/edms/customsbroker/CustomsBrokerController.java:51) |
| GET | `/api/v1/customs-brokers/deleted` | `CUSTOMS_BROKER_VIEW_DELETED` | `CustomsBrokerController.listDeleted` (src/main/java/com/almanara/edms/customsbroker/CustomsBrokerController.java:72) |
| DELETE | `/api/v1/customs-brokers/{id}` | `CUSTOMS_BROKER_DELETE` | `CustomsBrokerController.delete` (src/main/java/com/almanara/edms/customsbroker/CustomsBrokerController.java:65) |
| GET | `/api/v1/customs-brokers/{id}` | `CUSTOMS_BROKER_READ` | `CustomsBrokerController.getById` (src/main/java/com/almanara/edms/customsbroker/CustomsBrokerController.java:44) |
| PUT | `/api/v1/customs-brokers/{id}` | `CUSTOMS_BROKER_UPDATE` | `CustomsBrokerController.update` (src/main/java/com/almanara/edms/customsbroker/CustomsBrokerController.java:58) |
| DELETE | `/api/v1/customs-brokers/{id}/purge` | `CUSTOMS_BROKER_PURGE` | `CustomsBrokerController.purge` (src/main/java/com/almanara/edms/customsbroker/CustomsBrokerController.java:82) |

## document

Documents (types, numbering, templates, generation, selections, signatures, bulk).

| Method | Path | Authority | Handler (file:line of the Java method declaration) |
|---|---|---|---|
| GET | `/api/v1/document-selections` | `DOCUMENT_READ` | `DocumentSelectionController.list` (src/main/java/com/almanara/edms/document/selection/DocumentSelectionController.java:35) |
| POST | `/api/v1/document-selections` | `DOCUMENT_CREATE` | `DocumentSelectionController.create` (src/main/java/com/almanara/edms/document/selection/DocumentSelectionController.java:52) |
| DELETE | `/api/v1/document-selections/by-document/{documentId}` | `DOCUMENT_DELETE` | `DocumentSelectionController.deleteSelectionsByDocument` (src/main/java/com/almanara/edms/document/selection/DocumentSelectionController.java:98) |
| GET | `/api/v1/document-selections/by-document/{documentId}` | `DOCUMENT_READ` | `DocumentSelectionController.getSelectionsByDocument` (src/main/java/com/almanara/edms/document/selection/DocumentSelectionController.java:91) |
| POST | `/api/v1/document-selections/by-document/{documentId}` | `DOCUMENT_UPDATE` | `DocumentSelectionController.saveSelections` (src/main/java/com/almanara/edms/document/selection/DocumentSelectionController.java:105) |
| GET | `/api/v1/document-selections/deleted` | `DOCUMENT_SELECTION_VIEW_DELETED` | `DocumentSelectionController.listDeleted` (src/main/java/com/almanara/edms/document/selection/DocumentSelectionController.java:75) |
| DELETE | `/api/v1/document-selections/{id}` | `DOCUMENT_DELETE` | `DocumentSelectionController.delete` (src/main/java/com/almanara/edms/document/selection/DocumentSelectionController.java:68) |
| GET | `/api/v1/document-selections/{id}` | `DOCUMENT_READ` | `DocumentSelectionController.getById` (src/main/java/com/almanara/edms/document/selection/DocumentSelectionController.java:45) |
| PUT | `/api/v1/document-selections/{id}` | `DOCUMENT_UPDATE` | `DocumentSelectionController.update` (src/main/java/com/almanara/edms/document/selection/DocumentSelectionController.java:59) |
| DELETE | `/api/v1/document-selections/{id}/purge` | `DOCUMENT_SELECTION_PURGE` | `DocumentSelectionController.purge` (src/main/java/com/almanara/edms/document/selection/DocumentSelectionController.java:85) |
| GET | `/api/v1/document-templates` | `TEMPLATE_READ` | `DocumentTemplateController.list` (src/main/java/com/almanara/edms/document/template/DocumentTemplateController.java:44) |
| POST | `/api/v1/document-templates` | `TEMPLATE_CREATE` | `DocumentTemplateController.create` (src/main/java/com/almanara/edms/document/template/DocumentTemplateController.java:61) |
| GET | `/api/v1/document-templates/deleted` | `TEMPLATE_VIEW_DELETED` | `DocumentTemplateController.listDeleted` (src/main/java/com/almanara/edms/document/template/DocumentTemplateController.java:83) |
| DELETE | `/api/v1/document-templates/{id}` | `TEMPLATE_DELETE` | `DocumentTemplateController.delete` (src/main/java/com/almanara/edms/document/template/DocumentTemplateController.java:76) |
| GET | `/api/v1/document-templates/{id}` | `TEMPLATE_READ` | `DocumentTemplateController.getById` (src/main/java/com/almanara/edms/document/template/DocumentTemplateController.java:54) |
| PUT | `/api/v1/document-templates/{id}` | `TEMPLATE_UPDATE` | `DocumentTemplateController.update` (src/main/java/com/almanara/edms/document/template/DocumentTemplateController.java:68) |
| DELETE | `/api/v1/document-templates/{id}/purge` | `TEMPLATE_PURGE` | `DocumentTemplateController.purge` (src/main/java/com/almanara/edms/document/template/DocumentTemplateController.java:93) |
| GET | `/api/v1/document-types` | `DOCUMENT_TYPE_READ` | `DocumentTypeController.list` (src/main/java/com/almanara/edms/document/type/DocumentTypeController.java:60) |
| POST | `/api/v1/document-types` | `DOCUMENT_TYPE_CREATE` | `DocumentTypeController.create` (src/main/java/com/almanara/edms/document/type/DocumentTypeController.java:77) |
| GET | `/api/v1/document-types/deleted` | `DOCUMENT_TYPE_VIEW_DELETED` | `DocumentTypeController.listDeleted` (src/main/java/com/almanara/edms/document/type/DocumentTypeController.java:99) |
| GET | `/api/v1/document-types/shipment-defaults` | `any of(DOCUMENT_TYPE_READ, DOCUMENT_GENERATE` | `DocumentTypeController.shipmentDefaults` (src/main/java/com/almanara/edms/document/type/DocumentTypeController.java:40) |
| PUT | `/api/v1/document-types/shipment-defaults` | `DOCUMENT_TYPE_UPDATE` | `DocumentTypeController.replaceShipmentDefaults` (src/main/java/com/almanara/edms/document/type/DocumentTypeController.java:46) |
| DELETE | `/api/v1/document-types/{id}` | `DOCUMENT_TYPE_DELETE` | `DocumentTypeController.delete` (src/main/java/com/almanara/edms/document/type/DocumentTypeController.java:92) |
| GET | `/api/v1/document-types/{id}` | `DOCUMENT_TYPE_READ` | `DocumentTypeController.getById` (src/main/java/com/almanara/edms/document/type/DocumentTypeController.java:70) |
| PUT | `/api/v1/document-types/{id}` | `DOCUMENT_TYPE_UPDATE` | `DocumentTypeController.update` (src/main/java/com/almanara/edms/document/type/DocumentTypeController.java:84) |
| DELETE | `/api/v1/document-types/{id}/purge` | `DOCUMENT_TYPE_PURGE` | `DocumentTypeController.purge` (src/main/java/com/almanara/edms/document/type/DocumentTypeController.java:109) |
| GET | `/api/v1/documents` | `DOCUMENT_READ` | `GeneratedDocumentController.list` (src/main/java/com/almanara/edms/document/generated/GeneratedDocumentController.java:54) |
| POST | `/api/v1/documents` | `DOCUMENT_CREATE` | `GeneratedDocumentController.create` (src/main/java/com/almanara/edms/document/generated/GeneratedDocumentController.java:71) |
| GET | `/api/v1/documents/deleted` | `DOCUMENT_VIEW_DELETED` ⚠ | `GeneratedDocumentController.listDeleted` (src/main/java/com/almanara/edms/document/generated/GeneratedDocumentController.java:177) |
| POST | `/api/v1/documents/generate` | `DOCUMENT_GENERATE` | `DocumentGenerationController.generateUnified` (src/main/java/com/almanara/edms/document/engine/controller/DocumentGenerationController.java:50) |
| DELETE | `/api/v1/documents/{id}` | `DOCUMENT_DELETE` | `GeneratedDocumentController.delete` (src/main/java/com/almanara/edms/document/generated/GeneratedDocumentController.java:91) |
| GET | `/api/v1/documents/{id}` | `DOCUMENT_READ` | `GeneratedDocumentController.getById` (src/main/java/com/almanara/edms/document/generated/GeneratedDocumentController.java:64) |
| PUT | `/api/v1/documents/{id}` | `DOCUMENT_UPDATE` | `GeneratedDocumentController.update` (src/main/java/com/almanara/edms/document/generated/GeneratedDocumentController.java:80) |
| GET | `/api/v1/documents/{id}/data` | `DOCUMENT_READ` | `GeneratedDocumentController.getData` (src/main/java/com/almanara/edms/document/generated/GeneratedDocumentController.java:148) |
| GET | `/api/v1/documents/{id}/download` | `DOCUMENT_DOWNLOAD` | `GeneratedDocumentController.download` (src/main/java/com/almanara/edms/document/generated/GeneratedDocumentController.java:97) |
| GET | `/api/v1/documents/{id}/presigned-url` | `DOCUMENT_DOWNLOAD` | `GeneratedDocumentController.getPresignedUrl` (src/main/java/com/almanara/edms/document/generated/GeneratedDocumentController.java:109) |
| DELETE | `/api/v1/documents/{id}/purge` | `DOCUMENT_PURGE` ⚠ | `GeneratedDocumentController.purge` (src/main/java/com/almanara/edms/document/generated/GeneratedDocumentController.java:186) |
| POST | `/api/v1/documents/{id}/regenerate` | `DOCUMENT_GENERATE` | `GeneratedDocumentController.regenerate` (src/main/java/com/almanara/edms/document/generated/GeneratedDocumentController.java:168) |
| POST | `/api/v1/documents/{id}/requeue` | `DOCUMENT_GENERATE` | `DocumentGenerationController.requeue` (src/main/java/com/almanara/edms/document/engine/controller/DocumentGenerationController.java:109) |
| PUT | `/api/v1/documents/{id}/runtime-values` | `DOCUMENT_UPDATE` | `GeneratedDocumentController.updateRuntimeValues` (src/main/java/com/almanara/edms/document/generated/GeneratedDocumentController.java:141) |
| GET | `/api/v1/documents/{id}/snapshot` | `DOCUMENT_READ` | `GeneratedDocumentController.getSnapshot` (src/main/java/com/almanara/edms/document/generated/GeneratedDocumentController.java:154) |
| PUT | `/api/v1/documents/{id}/snapshot` | `DOCUMENT_UPDATE` | `GeneratedDocumentController.updateSnapshot` (src/main/java/com/almanara/edms/document/generated/GeneratedDocumentController.java:161) |
| PATCH | `/api/v1/documents/{id}/status` | `DOCUMENT_UPDATE` | `GeneratedDocumentController.changeStatus` (src/main/java/com/almanara/edms/document/generated/GeneratedDocumentController.java:124) |
| PATCH | `/api/v1/documents/{id}/unsync` | `DOCUMENT_UPDATE` | `GeneratedDocumentController.unsync` (src/main/java/com/almanara/edms/document/generated/GeneratedDocumentController.java:131) |
| GET | `/api/v1/numbering/configurations` | `DOCUMENT_TYPE_READ` | `NumberingController.listConfigurations` (src/main/java/com/almanara/edms/document/numbering/NumberingController.java:47) |
| POST | `/api/v1/numbering/configurations` | `DOCUMENT_TYPE_CREATE` | `NumberingController.createConfiguration` (src/main/java/com/almanara/edms/document/numbering/NumberingController.java:68) |
| GET | `/api/v1/numbering/configurations/by-document-type/{documentTypeCode}` | `DOCUMENT_TYPE_READ` | `NumberingController.getConfigurationByDocumentType` (src/main/java/com/almanara/edms/document/numbering/NumberingController.java:61) |
| GET | `/api/v1/numbering/configurations/deleted` | `DOCUMENT_TYPE_VIEW_DELETED` | `NumberingController.listDeletedConfigurations` (src/main/java/com/almanara/edms/document/numbering/NumberingController.java:91) |
| DELETE | `/api/v1/numbering/configurations/{id}` | `DOCUMENT_TYPE_DELETE` | `NumberingController.deleteConfiguration` (src/main/java/com/almanara/edms/document/numbering/NumberingController.java:83) |
| GET | `/api/v1/numbering/configurations/{id}` | `DOCUMENT_TYPE_READ` | `NumberingController.getConfigurationById` (src/main/java/com/almanara/edms/document/numbering/NumberingController.java:55) |
| PUT | `/api/v1/numbering/configurations/{id}` | `DOCUMENT_TYPE_UPDATE` | `NumberingController.updateConfiguration` (src/main/java/com/almanara/edms/document/numbering/NumberingController.java:75) |
| DELETE | `/api/v1/numbering/configurations/{id}/purge` | `DOCUMENT_TYPE_PURGE` | `NumberingController.purgeConfiguration` (src/main/java/com/almanara/edms/document/numbering/NumberingController.java:99) |
| POST | `/api/v1/numbering/generate/{documentTypeCode}` | `DOCUMENT_GENERATE` | `NumberingController.generateNumber` (src/main/java/com/almanara/edms/document/numbering/NumberingController.java:38) |
| GET | `/api/v1/shipments/{shipmentId}/bulk-document-generation` | `SHIPMENT_READ and DOCUMENT_READ` | `ShipmentBulkReconciliationController.reconcile` (src/main/java/com/almanara/edms/document/engine/controller/ShipmentBulkReconciliationController.java:34) |
| POST | `/api/v1/shipments/{shipmentId}/bulk-document-generation` | `DOCUMENT_GENERATE and SHIPMENT_READ` | `ShipmentBulkGenerationController.generate` (src/main/java/com/almanara/edms/document/engine/controller/ShipmentBulkGenerationController.java:52) |
| POST | `/api/v1/shipments/{shipmentId}/bulk-document-generation/retry-failed` | `DOCUMENT_GENERATE and SHIPMENT_READ` | `ShipmentBulkRetryFailedController.retryFailed` (src/main/java/com/almanara/edms/document/engine/controller/ShipmentBulkRetryFailedController.java:53) |
| GET | `/api/v1/signatures` | `SIGNATURE_READ` | `SignatureController.listMine` (src/main/java/com/almanara/edms/document/signature/controller/SignatureController.java:71) |
| POST | `/api/v1/signatures` | `SIGNATURE_CREATE` | `SignatureController.create` (src/main/java/com/almanara/edms/document/signature/controller/SignatureController.java:133) |
| GET | `/api/v1/signatures/deleted` | `SIGNATURE_VIEW_DELETED` | `SignatureController.listDeleted` (src/main/java/com/almanara/edms/document/signature/controller/SignatureController.java:84) |
| DELETE | `/api/v1/signatures/{id}` | `SIGNATURE_DELETE` | `SignatureController.delete` (src/main/java/com/almanara/edms/document/signature/controller/SignatureController.java:157) |
| PUT | `/api/v1/signatures/{id}` | `SIGNATURE_UPDATE` | `SignatureController.update` (src/main/java/com/almanara/edms/document/signature/controller/SignatureController.java:143) |
| PATCH | `/api/v1/signatures/{id}/default` | `SIGNATURE_UPDATE` | `SignatureController.setAsDefault` (src/main/java/com/almanara/edms/document/signature/controller/SignatureController.java:151) |
| GET | `/api/v1/signatures/{id}/image` | `SIGNATURE_READ` | `SignatureController.getImage` (src/main/java/com/almanara/edms/document/signature/controller/SignatureController.java:108) |
| DELETE | `/api/v1/signatures/{id}/purge` | `SIGNATURE_PURGE` | `SignatureController.purge` (src/main/java/com/almanara/edms/document/signature/controller/SignatureController.java:164) |
| POST | `/api/v1/template-mapper/create-from-mapping` | `TEMPLATE_CREATE` | `TemplateMappingController.createFromMapping` (src/main/java/com/almanara/edms/document/template/controller/TemplateMappingController.java:46) |
| POST | `/api/v1/template-mapper/upload-and-analyze` | `TEMPLATE_CREATE` | `TemplateMappingController.uploadAndAnalyze` (src/main/java/com/almanara/edms/document/template/controller/TemplateMappingController.java:36) |
| GET | `/api/v1/template-versions/latest` | `TEMPLATE_READ` | `TemplateVersionController.getLatestPublished` (src/main/java/com/almanara/edms/document/template/controller/TemplateVersionController.java:87) |
| GET | `/api/v1/template-versions/templates/{templateId}/versions` | `TEMPLATE_READ` | `TemplateVersionController.getVersions` (src/main/java/com/almanara/edms/document/template/controller/TemplateVersionController.java:75) |
| POST | `/api/v1/template-versions/templates/{templateId}/versions` | `TEMPLATE_CREATE` | `TemplateVersionController.createDraft` (src/main/java/com/almanara/edms/document/template/controller/TemplateVersionController.java:61) |
| DELETE | `/api/v1/template-versions/{versionId}` | `TEMPLATE_DELETE` | `TemplateVersionController.deleteDraft` (src/main/java/com/almanara/edms/document/template/controller/TemplateVersionController.java:95) |
| GET | `/api/v1/template-versions/{versionId}` | `TEMPLATE_READ` | `TemplateVersionController.getVersion` (src/main/java/com/almanara/edms/document/template/controller/TemplateVersionController.java:81) |
| GET | `/api/v1/template-versions/{versionId}/analysis` | `TEMPLATE_READ` | `TemplateVersionController.analysis` (src/main/java/com/almanara/edms/document/template/controller/TemplateVersionController.java:29) |
| GET | `/api/v1/template-versions/{versionId}/file` | `TEMPLATE_READ` | `TemplateVersionController.file` (src/main/java/com/almanara/edms/document/template/controller/TemplateVersionController.java:37) |
| GET | `/api/v1/template-versions/{versionId}/preview` | `TEMPLATE_READ` | `TemplateVersionController.preview` (src/main/java/com/almanara/edms/document/template/controller/TemplateVersionController.java:45) |
| PATCH | `/api/v1/template-versions/{versionId}/publish` | `TEMPLATE_PUBLISH` | `TemplateVersionController.publish` (src/main/java/com/almanara/edms/document/template/controller/TemplateVersionController.java:69) |
| GET | `/api/v1/templates` | `TEMPLATE_READ` | `TemplateController.list` (src/main/java/com/almanara/edms/document/template/controller/TemplateController.java:35) |
| POST | `/api/v1/templates` | `TEMPLATE_CREATE` | `TemplateController.create` (src/main/java/com/almanara/edms/document/template/controller/TemplateController.java:52) |
| GET | `/api/v1/templates/deleted` | `TEMPLATE_VIEW_DELETED` | `TemplateController.listDeleted` (src/main/java/com/almanara/edms/document/template/controller/TemplateController.java:73) |
| POST | `/api/v1/templates/with-version` | `TEMPLATE_CREATE` | `TemplateController.createWithVersion` (src/main/java/com/almanara/edms/document/template/controller/TemplateController.java:89) |
| DELETE | `/api/v1/templates/{id}` | `TEMPLATE_DELETE` | `TemplateController.delete` (src/main/java/com/almanara/edms/document/template/controller/TemplateController.java:66) |
| GET | `/api/v1/templates/{id}` | `TEMPLATE_READ` | `TemplateController.getById` (src/main/java/com/almanara/edms/document/template/controller/TemplateController.java:45) |
| PUT | `/api/v1/templates/{id}` | `TEMPLATE_UPDATE` | `TemplateController.update` (src/main/java/com/almanara/edms/document/template/controller/TemplateController.java:59) |
| DELETE | `/api/v1/templates/{id}/purge` | `TEMPLATE_PURGE` | `TemplateController.purge` (src/main/java/com/almanara/edms/document/template/controller/TemplateController.java:83) |

## email

Email.

| Method | Path | Authority | Handler (file:line of the Java method declaration) |
|---|---|---|---|
| GET | `/api/v1/email-templates` | `TEMPLATE_READ` | `EmailTemplateController.list` (src/main/java/com/almanara/edms/email/controller/EmailTemplateController.java:34) |
| POST | `/api/v1/email-templates` | `TEMPLATE_CREATE` | `EmailTemplateController.create` (src/main/java/com/almanara/edms/email/controller/EmailTemplateController.java:51) |
| GET | `/api/v1/email-templates/deleted` | `TEMPLATE_VIEW_DELETED` | `EmailTemplateController.listDeleted` (src/main/java/com/almanara/edms/email/controller/EmailTemplateController.java:72) |
| DELETE | `/api/v1/email-templates/{id}` | `TEMPLATE_DELETE` | `EmailTemplateController.delete` (src/main/java/com/almanara/edms/email/controller/EmailTemplateController.java:65) |
| GET | `/api/v1/email-templates/{id}` | `TEMPLATE_READ` | `EmailTemplateController.getById` (src/main/java/com/almanara/edms/email/controller/EmailTemplateController.java:44) |
| PUT | `/api/v1/email-templates/{id}` | `TEMPLATE_UPDATE` | `EmailTemplateController.update` (src/main/java/com/almanara/edms/email/controller/EmailTemplateController.java:58) |
| DELETE | `/api/v1/email-templates/{id}/purge` | `TEMPLATE_PURGE` | `EmailTemplateController.purge` (src/main/java/com/almanara/edms/email/controller/EmailTemplateController.java:82) |
| POST | `/api/v1/email/send/async` | `EMAIL_SEND` | `EmailSendController.sendAsync` (src/main/java/com/almanara/edms/email/controller/EmailSendController.java:45) |
| POST | `/api/v1/email/send/sync` | `EMAIL_SEND` | `EmailSendController.sendSync` (src/main/java/com/almanara/edms/email/controller/EmailSendController.java:37) |
| POST | `/api/v1/emails` | `EMAIL_SEND` | `EmailController.queue` (src/main/java/com/almanara/edms/email/message/controller/EmailController.java:74) |

## finance

Finance.

| Method | Path | Authority | Handler (file:line of the Java method declaration) |
|---|---|---|---|
| GET | `/api/v1/expense-categories` | `EXPENSE_CATEGORY_READ` | `ExpenseCategoryController.list` (src/main/java/com/almanara/edms/finance/expensecategory/controller/ExpenseCategoryController.java:45) |
| POST | `/api/v1/expense-categories` | `EXPENSE_CATEGORY_CREATE` | `ExpenseCategoryController.create` (src/main/java/com/almanara/edms/finance/expensecategory/controller/ExpenseCategoryController.java:62) |
| GET | `/api/v1/expense-categories/deleted` | `EXPENSE_CATEGORY_VIEW_DELETED` | `ExpenseCategoryController.listDeleted` (src/main/java/com/almanara/edms/finance/expensecategory/controller/ExpenseCategoryController.java:86) |
| DELETE | `/api/v1/expense-categories/{id}` | `EXPENSE_CATEGORY_DELETE` | `ExpenseCategoryController.delete` (src/main/java/com/almanara/edms/finance/expensecategory/controller/ExpenseCategoryController.java:79) |
| GET | `/api/v1/expense-categories/{id}` | `EXPENSE_CATEGORY_READ` | `ExpenseCategoryController.getById` (src/main/java/com/almanara/edms/finance/expensecategory/controller/ExpenseCategoryController.java:55) |
| PUT | `/api/v1/expense-categories/{id}` | `EXPENSE_CATEGORY_UPDATE` | `ExpenseCategoryController.update` (src/main/java/com/almanara/edms/finance/expensecategory/controller/ExpenseCategoryController.java:70) |
| DELETE | `/api/v1/expense-categories/{id}/purge` | `EXPENSE_CATEGORY_PURGE` | `ExpenseCategoryController.purge` (src/main/java/com/almanara/edms/finance/expensecategory/controller/ExpenseCategoryController.java:96) |
| GET | `/api/v1/finance-settings` | `FINANCE_SETTINGS_READ` | `FinanceSettingsController.get` (src/main/java/com/almanara/edms/finance/settings/controller/FinanceSettingsController.java:37) |
| PUT | `/api/v1/finance-settings` | `FINANCE_SETTINGS_UPDATE` | `FinanceSettingsController.update` (src/main/java/com/almanara/edms/finance/settings/controller/FinanceSettingsController.java:43) |
| GET | `/api/v1/finance/summary` | `FINANCE_SUMMARY_READ` | `FinanceSummaryController.get` (src/main/java/com/almanara/edms/finance/summary/controller/FinanceSummaryController.java:24) |
| POST | `/api/v1/finance/summary/recalculate` | `FINANCE_REPORT_READ` | `FinanceSummaryController.recalculate` (src/main/java/com/almanara/edms/finance/summary/controller/FinanceSummaryController.java:30) |
| GET | `/api/v1/financial-documents` | `FINANCIAL_DOCUMENT_READ` | `FinancialDocumentController.list` (src/main/java/com/almanara/edms/finance/document/controller/FinancialDocumentController.java:36) |
| GET | `/api/v1/financial-documents/by-document/{documentId}` | `FINANCIAL_DOCUMENT_READ` | `FinancialDocumentController.getByDocumentId` (src/main/java/com/almanara/edms/finance/document/controller/FinancialDocumentController.java:49) |
| GET | `/api/v1/financial-documents/{id}` | `FINANCIAL_DOCUMENT_READ` | `FinancialDocumentController.getById` (src/main/java/com/almanara/edms/finance/document/controller/FinancialDocumentController.java:43) |
| GET | `/api/v1/payment-methods` | `PAYMENT_METHOD_READ` | `PaymentMethodController.list` (src/main/java/com/almanara/edms/finance/paymentmethod/controller/PaymentMethodController.java:45) |
| POST | `/api/v1/payment-methods` | `PAYMENT_METHOD_CREATE` | `PaymentMethodController.create` (src/main/java/com/almanara/edms/finance/paymentmethod/controller/PaymentMethodController.java:62) |
| GET | `/api/v1/payment-methods/deleted` | `PAYMENT_METHOD_VIEW_DELETED` | `PaymentMethodController.listDeleted` (src/main/java/com/almanara/edms/finance/paymentmethod/controller/PaymentMethodController.java:86) |
| DELETE | `/api/v1/payment-methods/{id}` | `PAYMENT_METHOD_DELETE` | `PaymentMethodController.delete` (src/main/java/com/almanara/edms/finance/paymentmethod/controller/PaymentMethodController.java:79) |
| GET | `/api/v1/payment-methods/{id}` | `PAYMENT_METHOD_READ` | `PaymentMethodController.getById` (src/main/java/com/almanara/edms/finance/paymentmethod/controller/PaymentMethodController.java:55) |
| PUT | `/api/v1/payment-methods/{id}` | `PAYMENT_METHOD_UPDATE` | `PaymentMethodController.update` (src/main/java/com/almanara/edms/finance/paymentmethod/controller/PaymentMethodController.java:70) |
| DELETE | `/api/v1/payment-methods/{id}/purge` | `PAYMENT_METHOD_PURGE` | `PaymentMethodController.purge` (src/main/java/com/almanara/edms/finance/paymentmethod/controller/PaymentMethodController.java:96) |

## freightforwarder

Freight forwarders.

| Method | Path | Authority | Handler (file:line of the Java method declaration) |
|---|---|---|---|
| GET | `/api/v1/freight-forwarders` | `FREIGHT_FORWARDER_READ` | `FreightForwarderController.list` (src/main/java/com/almanara/edms/freightforwarder/FreightForwarderController.java:37) |
| POST | `/api/v1/freight-forwarders` | `FREIGHT_FORWARDER_CREATE` | `FreightForwarderController.create` (src/main/java/com/almanara/edms/freightforwarder/FreightForwarderController.java:54) |
| GET | `/api/v1/freight-forwarders/deleted` | `FREIGHT_FORWARDER_VIEW_DELETED` | `FreightForwarderController.listDeleted` (src/main/java/com/almanara/edms/freightforwarder/FreightForwarderController.java:75) |
| DELETE | `/api/v1/freight-forwarders/{id}` | `FREIGHT_FORWARDER_DELETE` | `FreightForwarderController.delete` (src/main/java/com/almanara/edms/freightforwarder/FreightForwarderController.java:68) |
| GET | `/api/v1/freight-forwarders/{id}` | `FREIGHT_FORWARDER_READ` | `FreightForwarderController.getById` (src/main/java/com/almanara/edms/freightforwarder/FreightForwarderController.java:47) |
| PUT | `/api/v1/freight-forwarders/{id}` | `FREIGHT_FORWARDER_UPDATE` | `FreightForwarderController.update` (src/main/java/com/almanara/edms/freightforwarder/FreightForwarderController.java:61) |
| DELETE | `/api/v1/freight-forwarders/{id}/purge` | `FREIGHT_FORWARDER_PURGE` | `FreightForwarderController.purge` (src/main/java/com/almanara/edms/freightforwarder/FreightForwarderController.java:85) |

## hr

HR.

| Method | Path | Authority | Handler (file:line of the Java method declaration) |
|---|---|---|---|
| GET | `/api/v1/departments` | `DEPARTMENT_READ` | `DepartmentController.list` (src/main/java/com/almanara/edms/hr/department/controller/DepartmentController.java:45) |
| POST | `/api/v1/departments` | `DEPARTMENT_CREATE` | `DepartmentController.create` (src/main/java/com/almanara/edms/hr/department/controller/DepartmentController.java:62) |
| GET | `/api/v1/departments/deleted` | `DEPARTMENT_VIEW_DELETED` | `DepartmentController.listDeleted` (src/main/java/com/almanara/edms/hr/department/controller/DepartmentController.java:85) |
| DELETE | `/api/v1/departments/{id}` | `DEPARTMENT_DELETE` | `DepartmentController.delete` (src/main/java/com/almanara/edms/hr/department/controller/DepartmentController.java:78) |
| GET | `/api/v1/departments/{id}` | `DEPARTMENT_READ` | `DepartmentController.getById` (src/main/java/com/almanara/edms/hr/department/controller/DepartmentController.java:55) |
| PUT | `/api/v1/departments/{id}` | `DEPARTMENT_UPDATE` | `DepartmentController.update` (src/main/java/com/almanara/edms/hr/department/controller/DepartmentController.java:69) |
| DELETE | `/api/v1/departments/{id}/purge` | `DEPARTMENT_PURGE` | `DepartmentController.purge` (src/main/java/com/almanara/edms/hr/department/controller/DepartmentController.java:95) |
| GET | `/api/v1/employees` | `EMPLOYEE_READ` | `EmployeeController.list` (src/main/java/com/almanara/edms/hr/employee/controller/EmployeeController.java:47) |
| POST | `/api/v1/employees` | `EMPLOYEE_CREATE and USER_CREATE` | `EmployeeController.create` (src/main/java/com/almanara/edms/hr/employee/controller/EmployeeController.java:64) |
| GET | `/api/v1/employees/deleted` | `EMPLOYEE_VIEW_DELETED` | `EmployeeController.listDeleted` (src/main/java/com/almanara/edms/hr/employee/controller/EmployeeController.java:92) |
| DELETE | `/api/v1/employees/{id}` | `EMPLOYEE_DELETE` | `EmployeeController.delete` (src/main/java/com/almanara/edms/hr/employee/controller/EmployeeController.java:85) |
| GET | `/api/v1/employees/{id}` | `EMPLOYEE_READ` | `EmployeeController.getById` (src/main/java/com/almanara/edms/hr/employee/controller/EmployeeController.java:57) |
| PUT | `/api/v1/employees/{id}` | `EMPLOYEE_UPDATE` | `EmployeeController.update` (src/main/java/com/almanara/edms/hr/employee/controller/EmployeeController.java:71) |
| DELETE | `/api/v1/employees/{id}/purge` | `EMPLOYEE_PURGE` | `EmployeeController.purge` (src/main/java/com/almanara/edms/hr/employee/controller/EmployeeController.java:102) |
| PATCH | `/api/v1/employees/{id}/terminate` | `EMPLOYEE_TERMINATE` | `EmployeeController.terminate` (src/main/java/com/almanara/edms/hr/employee/controller/EmployeeController.java:109) |
| GET | `/api/v1/positions` | `POSITION_READ` | `PositionController.list` (src/main/java/com/almanara/edms/hr/position/controller/PositionController.java:37) |
| POST | `/api/v1/positions` | `POSITION_CREATE` | `PositionController.create` (src/main/java/com/almanara/edms/hr/position/controller/PositionController.java:54) |
| GET | `/api/v1/positions/deleted` | `POSITION_VIEW_DELETED` | `PositionController.listDeleted` (src/main/java/com/almanara/edms/hr/position/controller/PositionController.java:77) |
| DELETE | `/api/v1/positions/{id}` | `POSITION_DELETE` | `PositionController.delete` (src/main/java/com/almanara/edms/hr/position/controller/PositionController.java:70) |
| GET | `/api/v1/positions/{id}` | `POSITION_READ` | `PositionController.getById` (src/main/java/com/almanara/edms/hr/position/controller/PositionController.java:47) |
| PUT | `/api/v1/positions/{id}` | `POSITION_UPDATE` | `PositionController.update` (src/main/java/com/almanara/edms/hr/position/controller/PositionController.java:61) |
| DELETE | `/api/v1/positions/{id}/purge` | `POSITION_PURGE` | `PositionController.purge` (src/main/java/com/almanara/edms/hr/position/controller/PositionController.java:87) |

## incoterm

Incoterms.

| Method | Path | Authority | Handler (file:line of the Java method declaration) |
|---|---|---|---|
| GET | `/api/v1/incoterms` | `INCOTERM_READ` | `IncotermController.list` (src/main/java/com/almanara/edms/incoterm/IncotermController.java:37) |
| POST | `/api/v1/incoterms` | `INCOTERM_CREATE` | `IncotermController.create` (src/main/java/com/almanara/edms/incoterm/IncotermController.java:54) |
| GET | `/api/v1/incoterms/deleted` | `INCOTERM_VIEW_DELETED` | `IncotermController.listDeleted` (src/main/java/com/almanara/edms/incoterm/IncotermController.java:75) |
| DELETE | `/api/v1/incoterms/{id}` | `INCOTERM_DELETE` | `IncotermController.delete` (src/main/java/com/almanara/edms/incoterm/IncotermController.java:68) |
| GET | `/api/v1/incoterms/{id}` | `INCOTERM_READ` | `IncotermController.getById` (src/main/java/com/almanara/edms/incoterm/IncotermController.java:47) |
| PUT | `/api/v1/incoterms/{id}` | `INCOTERM_UPDATE` | `IncotermController.update` (src/main/java/com/almanara/edms/incoterm/IncotermController.java:61) |
| DELETE | `/api/v1/incoterms/{id}/purge` | `INCOTERM_PURGE` | `IncotermController.purge` (src/main/java/com/almanara/edms/incoterm/IncotermController.java:85) |

## inspectioncompany

Inspection companies.

| Method | Path | Authority | Handler (file:line of the Java method declaration) |
|---|---|---|---|
| GET | `/api/v1/inspection-companies` | `INSPECTION_COMPANY_READ` | `InspectionCompanyController.list` (src/main/java/com/almanara/edms/inspectioncompany/InspectionCompanyController.java:37) |
| POST | `/api/v1/inspection-companies` | `INSPECTION_COMPANY_CREATE` | `InspectionCompanyController.create` (src/main/java/com/almanara/edms/inspectioncompany/InspectionCompanyController.java:54) |
| GET | `/api/v1/inspection-companies/deleted` | `INSPECTION_COMPANY_VIEW_DELETED` | `InspectionCompanyController.listDeleted` (src/main/java/com/almanara/edms/inspectioncompany/InspectionCompanyController.java:75) |
| DELETE | `/api/v1/inspection-companies/{id}` | `INSPECTION_COMPANY_DELETE` | `InspectionCompanyController.delete` (src/main/java/com/almanara/edms/inspectioncompany/InspectionCompanyController.java:68) |
| GET | `/api/v1/inspection-companies/{id}` | `INSPECTION_COMPANY_READ` | `InspectionCompanyController.getById` (src/main/java/com/almanara/edms/inspectioncompany/InspectionCompanyController.java:47) |
| PUT | `/api/v1/inspection-companies/{id}` | `INSPECTION_COMPANY_UPDATE` | `InspectionCompanyController.update` (src/main/java/com/almanara/edms/inspectioncompany/InspectionCompanyController.java:61) |
| DELETE | `/api/v1/inspection-companies/{id}/purge` | `INSPECTION_COMPANY_PURGE` | `InspectionCompanyController.purge` (src/main/java/com/almanara/edms/inspectioncompany/InspectionCompanyController.java:85) |

## notifyparty

Notify parties.

| Method | Path | Authority | Handler (file:line of the Java method declaration) |
|---|---|---|---|
| GET | `/api/v1/notify-parties` | `NOTIFY_PARTY_READ` | `NotifyPartyController.list` (src/main/java/com/almanara/edms/notifyparty/NotifyPartyController.java:37) |
| POST | `/api/v1/notify-parties` | `NOTIFY_PARTY_CREATE` | `NotifyPartyController.create` (src/main/java/com/almanara/edms/notifyparty/NotifyPartyController.java:54) |
| GET | `/api/v1/notify-parties/deleted` | `NOTIFY_PARTY_VIEW_DELETED` | `NotifyPartyController.listDeleted` (src/main/java/com/almanara/edms/notifyparty/NotifyPartyController.java:76) |
| DELETE | `/api/v1/notify-parties/{id}` | `NOTIFY_PARTY_DELETE` | `NotifyPartyController.delete` (src/main/java/com/almanara/edms/notifyparty/NotifyPartyController.java:69) |
| GET | `/api/v1/notify-parties/{id}` | `NOTIFY_PARTY_READ` | `NotifyPartyController.getById` (src/main/java/com/almanara/edms/notifyparty/NotifyPartyController.java:47) |
| PUT | `/api/v1/notify-parties/{id}` | `NOTIFY_PARTY_UPDATE` | `NotifyPartyController.update` (src/main/java/com/almanara/edms/notifyparty/NotifyPartyController.java:61) |
| DELETE | `/api/v1/notify-parties/{id}/purge` | `NOTIFY_PARTY_PURGE` | `NotifyPartyController.purge` (src/main/java/com/almanara/edms/notifyparty/NotifyPartyController.java:86) |

## order

Orders.

| Method | Path | Authority | Handler (file:line of the Java method declaration) |
|---|---|---|---|
| GET | `/api/v1/orders` | `ORDER_READ` | `OrderController.list` (src/main/java/com/almanara/edms/order/controller/OrderController.java:41) |
| POST | `/api/v1/orders` | `ORDER_CREATE` | `OrderController.create` (src/main/java/com/almanara/edms/order/controller/OrderController.java:58) |
| GET | `/api/v1/orders/by-number/{orderNumber}` | `ORDER_READ` | `OrderController.getByOrderNumber` (src/main/java/com/almanara/edms/order/controller/OrderController.java:120) |
| GET | `/api/v1/orders/deleted` | `ORDER_VIEW_DELETED` | `OrderController.listDeleted` (src/main/java/com/almanara/edms/order/controller/OrderController.java:89) |
| POST | `/api/v1/orders/with-customer` | `ORDER_CREATE and CUSTOMER_CREATE` | `OrderController.createWithCustomer` (src/main/java/com/almanara/edms/order/controller/OrderController.java:107) |
| DELETE | `/api/v1/orders/{id}` | `ORDER_DELETE` | `OrderController.delete` (src/main/java/com/almanara/edms/order/controller/OrderController.java:77) |
| GET | `/api/v1/orders/{id}` | `ORDER_READ` | `OrderController.getById` (src/main/java/com/almanara/edms/order/controller/OrderController.java:50) |
| PUT | `/api/v1/orders/{id}` | `ORDER_UPDATE` | `OrderController.update` (src/main/java/com/almanara/edms/order/controller/OrderController.java:68) |
| DELETE | `/api/v1/orders/{id}/purge` | `ORDER_PURGE` | `OrderController.purge` (src/main/java/com/almanara/edms/order/controller/OrderController.java:98) |

## packingtype

Packing types.

| Method | Path | Authority | Handler (file:line of the Java method declaration) |
|---|---|---|---|
| GET | `/api/v1/packing-types` | `PACKING_TYPE_READ` | `PackingTypeController.list` (src/main/java/com/almanara/edms/packingtype/PackingTypeController.java:37) |
| POST | `/api/v1/packing-types` | `PACKING_TYPE_CREATE` | `PackingTypeController.create` (src/main/java/com/almanara/edms/packingtype/PackingTypeController.java:54) |
| GET | `/api/v1/packing-types/deleted` | `PACKING_TYPE_VIEW_DELETED` | `PackingTypeController.listDeleted` (src/main/java/com/almanara/edms/packingtype/PackingTypeController.java:75) |
| DELETE | `/api/v1/packing-types/{id}` | `PACKING_TYPE_DELETE` | `PackingTypeController.delete` (src/main/java/com/almanara/edms/packingtype/PackingTypeController.java:68) |
| GET | `/api/v1/packing-types/{id}` | `PACKING_TYPE_READ` | `PackingTypeController.getById` (src/main/java/com/almanara/edms/packingtype/PackingTypeController.java:47) |
| PUT | `/api/v1/packing-types/{id}` | `PACKING_TYPE_UPDATE` | `PackingTypeController.update` (src/main/java/com/almanara/edms/packingtype/PackingTypeController.java:61) |
| DELETE | `/api/v1/packing-types/{id}/purge` | `PACKING_TYPE_PURGE` | `PackingTypeController.purge` (src/main/java/com/almanara/edms/packingtype/PackingTypeController.java:85) |

## paymentterm

Payment terms.

| Method | Path | Authority | Handler (file:line of the Java method declaration) |
|---|---|---|---|
| GET | `/api/v1/payment-terms` | `PAYMENT_TERM_READ` | `PaymentTermController.list` (src/main/java/com/almanara/edms/paymentterm/PaymentTermController.java:34) |
| POST | `/api/v1/payment-terms` | `PAYMENT_TERM_CREATE` | `PaymentTermController.create` (src/main/java/com/almanara/edms/paymentterm/PaymentTermController.java:51) |
| GET | `/api/v1/payment-terms/deleted` | `PAYMENT_TERM_VIEW_DELETED` | `PaymentTermController.listDeleted` (src/main/java/com/almanara/edms/paymentterm/PaymentTermController.java:72) |
| DELETE | `/api/v1/payment-terms/{id}` | `PAYMENT_TERM_DELETE` | `PaymentTermController.delete` (src/main/java/com/almanara/edms/paymentterm/PaymentTermController.java:65) |
| GET | `/api/v1/payment-terms/{id}` | `PAYMENT_TERM_READ` | `PaymentTermController.getById` (src/main/java/com/almanara/edms/paymentterm/PaymentTermController.java:44) |
| PUT | `/api/v1/payment-terms/{id}` | `PAYMENT_TERM_UPDATE` | `PaymentTermController.update` (src/main/java/com/almanara/edms/paymentterm/PaymentTermController.java:58) |
| DELETE | `/api/v1/payment-terms/{id}/purge` | `PAYMENT_TERM_PURGE` | `PaymentTermController.purge` (src/main/java/com/almanara/edms/paymentterm/PaymentTermController.java:82) |

## port

Ports.

| Method | Path | Authority | Handler (file:line of the Java method declaration) |
|---|---|---|---|
| GET | `/api/v1/ports` | `PORT_READ` | `PortController.list` (src/main/java/com/almanara/edms/port/PortController.java:34) |
| POST | `/api/v1/ports` | `PORT_CREATE` | `PortController.create` (src/main/java/com/almanara/edms/port/PortController.java:51) |
| GET | `/api/v1/ports/deleted` | `PORT_VIEW_DELETED` | `PortController.listDeleted` (src/main/java/com/almanara/edms/port/PortController.java:72) |
| DELETE | `/api/v1/ports/{id}` | `PORT_DELETE` | `PortController.delete` (src/main/java/com/almanara/edms/port/PortController.java:65) |
| GET | `/api/v1/ports/{id}` | `PORT_READ` | `PortController.getById` (src/main/java/com/almanara/edms/port/PortController.java:44) |
| PUT | `/api/v1/ports/{id}` | `PORT_UPDATE` | `PortController.update` (src/main/java/com/almanara/edms/port/PortController.java:58) |
| DELETE | `/api/v1/ports/{id}/purge` | `PORT_PURGE` | `PortController.purge` (src/main/java/com/almanara/edms/port/PortController.java:82) |

## product

Products.

| Method | Path | Authority | Handler (file:line of the Java method declaration) |
|---|---|---|---|
| GET | `/api/v1/products` | `PRODUCT_READ` | `ProductController.list` (src/main/java/com/almanara/edms/product/ProductController.java:37) |
| POST | `/api/v1/products` | `PRODUCT_CREATE` | `ProductController.create` (src/main/java/com/almanara/edms/product/ProductController.java:54) |
| GET | `/api/v1/products/deleted` | `PRODUCT_VIEW_DELETED` | `ProductController.listDeleted` (src/main/java/com/almanara/edms/product/ProductController.java:75) |
| DELETE | `/api/v1/products/{id}` | `PRODUCT_DELETE` | `ProductController.delete` (src/main/java/com/almanara/edms/product/ProductController.java:68) |
| GET | `/api/v1/products/{id}` | `PRODUCT_READ` | `ProductController.getById` (src/main/java/com/almanara/edms/product/ProductController.java:47) |
| PUT | `/api/v1/products/{id}` | `PRODUCT_UPDATE` | `ProductController.update` (src/main/java/com/almanara/edms/product/ProductController.java:61) |
| DELETE | `/api/v1/products/{id}/purge` | `PRODUCT_PURGE` | `ProductController.purge` (src/main/java/com/almanara/edms/product/ProductController.java:85) |

## productspec

Product specifications.

| Method | Path | Authority | Handler (file:line of the Java method declaration) |
|---|---|---|---|
| GET | `/api/v1/product-specifications` | `PRODUCT_SPECIFICATION_READ` | `ProductSpecificationController.list` (src/main/java/com/almanara/edms/productspec/ProductSpecificationController.java:34) |
| POST | `/api/v1/product-specifications` | `PRODUCT_SPECIFICATION_CREATE` | `ProductSpecificationController.create` (src/main/java/com/almanara/edms/productspec/ProductSpecificationController.java:51) |
| GET | `/api/v1/product-specifications/deleted` | `PRODUCT_SPECIFICATION_VIEW_DELETED` | `ProductSpecificationController.listDeleted` (src/main/java/com/almanara/edms/productspec/ProductSpecificationController.java:72) |
| DELETE | `/api/v1/product-specifications/{id}` | `PRODUCT_SPECIFICATION_DELETE` | `ProductSpecificationController.delete` (src/main/java/com/almanara/edms/productspec/ProductSpecificationController.java:65) |
| GET | `/api/v1/product-specifications/{id}` | `PRODUCT_SPECIFICATION_READ` | `ProductSpecificationController.getById` (src/main/java/com/almanara/edms/productspec/ProductSpecificationController.java:44) |
| PUT | `/api/v1/product-specifications/{id}` | `PRODUCT_SPECIFICATION_UPDATE` | `ProductSpecificationController.update` (src/main/java/com/almanara/edms/productspec/ProductSpecificationController.java:58) |
| DELETE | `/api/v1/product-specifications/{id}/purge` | `PRODUCT_SPECIFICATION_PURGE` | `ProductSpecificationController.purge` (src/main/java/com/almanara/edms/productspec/ProductSpecificationController.java:82) |

## reporting

Reporting.

| Method | Path | Authority | Handler (file:line of the Java method declaration) |
|---|---|---|---|
| GET | `/api/v1/reports/dashboard` | `REPORT_READ` | `ReportingController.getDashboard` (src/main/java/com/almanara/edms/reporting/controller/ReportingController.java:23) |
| GET | `/api/v1/reports/documents` | `REPORT_READ` | `ReportingController.getDocumentReport` (src/main/java/com/almanara/edms/reporting/controller/ReportingController.java:29) |
| GET | `/api/v1/reports/shipments` | `REPORT_READ` | `ReportingController.getShipmentReport` (src/main/java/com/almanara/edms/reporting/controller/ReportingController.java:35) |

## security

Security (auth, users, roles, permissions).

| Method | Path | Authority | Handler (file:line of the Java method declaration) |
|---|---|---|---|
| POST | `/api/v1/auth/forgot-password` | public (`/api/v1/auth/**` is permitAll) | `AuthController.forgotPassword` (src/main/java/com/almanara/edms/security/controller/AuthController.java:57) |
| POST | `/api/v1/auth/login` | public (`/api/v1/auth/**` is permitAll) | `AuthController.login` (src/main/java/com/almanara/edms/security/controller/AuthController.java:41) |
| POST | `/api/v1/auth/logout` | public (`/api/v1/auth/**` is permitAll) | `AuthController.logout` (src/main/java/com/almanara/edms/security/controller/AuthController.java:84) |
| POST | `/api/v1/auth/logout-all` | public (`/api/v1/auth/**` is permitAll) | `AuthController.logoutAll` (src/main/java/com/almanara/edms/security/controller/AuthController.java:93) |
| POST | `/api/v1/auth/refresh` | public (`/api/v1/auth/**` is permitAll) | `AuthController.refresh` (src/main/java/com/almanara/edms/security/controller/AuthController.java:77) |
| POST | `/api/v1/auth/register` | public (`/api/v1/auth/**` is permitAll) | `AuthController.register` (src/main/java/com/almanara/edms/security/controller/AuthController.java:51) |
| POST | `/api/v1/auth/reset-password` | public (`/api/v1/auth/**` is permitAll) | `AuthController.resetPassword` (src/main/java/com/almanara/edms/security/controller/AuthController.java:65) |
| GET | `/api/v1/permissions` | `PERMISSION_READ` | `PermissionController.list` (src/main/java/com/almanara/edms/security/controller/PermissionController.java:34) |
| POST | `/api/v1/permissions` | `PERMISSION_CREATE` | `PermissionController.create` (src/main/java/com/almanara/edms/security/controller/PermissionController.java:51) |
| GET | `/api/v1/permissions/deleted` | `PERMISSION_VIEW_DELETED` | `PermissionController.listDeleted` (src/main/java/com/almanara/edms/security/controller/PermissionController.java:72) |
| DELETE | `/api/v1/permissions/{id}` | `PERMISSION_DELETE` | `PermissionController.delete` (src/main/java/com/almanara/edms/security/controller/PermissionController.java:65) |
| GET | `/api/v1/permissions/{id}` | `PERMISSION_READ` | `PermissionController.getById` (src/main/java/com/almanara/edms/security/controller/PermissionController.java:44) |
| PUT | `/api/v1/permissions/{id}` | `PERMISSION_UPDATE` | `PermissionController.update` (src/main/java/com/almanara/edms/security/controller/PermissionController.java:58) |
| DELETE | `/api/v1/permissions/{id}/purge` | `PERMISSION_PURGE` | `PermissionController.purge` (src/main/java/com/almanara/edms/security/controller/PermissionController.java:82) |
| GET | `/api/v1/roles` | `ROLE_READ` | `RoleController.list` (src/main/java/com/almanara/edms/security/controller/RoleController.java:36) |
| POST | `/api/v1/roles` | `ROLE_CREATE` | `RoleController.create` (src/main/java/com/almanara/edms/security/controller/RoleController.java:53) |
| GET | `/api/v1/roles/deleted` | `ROLE_VIEW_DELETED` | `RoleController.listDeleted` (src/main/java/com/almanara/edms/security/controller/RoleController.java:74) |
| DELETE | `/api/v1/roles/{id}` | `ROLE_DELETE` | `RoleController.delete` (src/main/java/com/almanara/edms/security/controller/RoleController.java:67) |
| GET | `/api/v1/roles/{id}` | `ROLE_READ` | `RoleController.getById` (src/main/java/com/almanara/edms/security/controller/RoleController.java:46) |
| PUT | `/api/v1/roles/{id}` | `ROLE_UPDATE` | `RoleController.update` (src/main/java/com/almanara/edms/security/controller/RoleController.java:60) |
| DELETE | `/api/v1/roles/{id}/permissions` | `ROLE_UPDATE` | `RoleController.removePermissions` (src/main/java/com/almanara/edms/security/controller/RoleController.java:107) |
| PATCH | `/api/v1/roles/{id}/permissions` | `ROLE_UPDATE` | `RoleController.patchPermissions` (src/main/java/com/almanara/edms/security/controller/RoleController.java:91) |
| POST | `/api/v1/roles/{id}/permissions` | `ROLE_UPDATE` | `RoleController.addPermissions` (src/main/java/com/almanara/edms/security/controller/RoleController.java:99) |
| DELETE | `/api/v1/roles/{id}/purge` | `ROLE_PURGE` | `RoleController.purge` (src/main/java/com/almanara/edms/security/controller/RoleController.java:84) |
| GET | `/api/v1/users` | `USER_READ` | `UserController.list` (src/main/java/com/almanara/edms/security/controller/UserController.java:36) |
| POST | `/api/v1/users` | `USER_CREATE` | `UserController.create` (src/main/java/com/almanara/edms/security/controller/UserController.java:53) |
| GET | `/api/v1/users/deleted` | `USER_VIEW_DELETED` | `UserController.listDeleted` (src/main/java/com/almanara/edms/security/controller/UserController.java:83) |
| DELETE | `/api/v1/users/{id}` | `USER_DELETE` | `UserController.delete` (src/main/java/com/almanara/edms/security/controller/UserController.java:76) |
| GET | `/api/v1/users/{id}` | `USER_READ` | `UserController.getById` (src/main/java/com/almanara/edms/security/controller/UserController.java:46) |
| PUT | `/api/v1/users/{id}` | `USER_UPDATE` | `UserController.update` (src/main/java/com/almanara/edms/security/controller/UserController.java:60) |
| DELETE | `/api/v1/users/{id}/purge` | `USER_PURGE` | `UserController.purge` (src/main/java/com/almanara/edms/security/controller/UserController.java:93) |
| PATCH | `/api/v1/users/{id}/status` | `USER_UPDATE` | `UserController.changeStatus` (src/main/java/com/almanara/edms/security/controller/UserController.java:67) |

## settings

System settings.

| Method | Path | Authority | Handler (file:line of the Java method declaration) |
|---|---|---|---|
| GET | `/api/v1/settings` | `SETTINGS_READ` | `SystemSettingController.list` (src/main/java/com/almanara/edms/settings/controller/SystemSettingController.java:34) |
| POST | `/api/v1/settings` | `SETTINGS_CREATE` | `SystemSettingController.create` (src/main/java/com/almanara/edms/settings/controller/SystemSettingController.java:51) |
| GET | `/api/v1/settings/deleted` | `SYSTEM_SETTING_VIEW_DELETED` | `SystemSettingController.listDeleted` (src/main/java/com/almanara/edms/settings/controller/SystemSettingController.java:72) |
| GET | `/api/v1/settings/key/{key}` | `SETTINGS_READ` | `SystemSettingController.getSetting` (src/main/java/com/almanara/edms/settings/controller/SystemSettingController.java:88) |
| DELETE | `/api/v1/settings/{id}` | `SETTINGS_DELETE` | `SystemSettingController.delete` (src/main/java/com/almanara/edms/settings/controller/SystemSettingController.java:65) |
| GET | `/api/v1/settings/{id}` | `SETTINGS_READ` | `SystemSettingController.getById` (src/main/java/com/almanara/edms/settings/controller/SystemSettingController.java:44) |
| PUT | `/api/v1/settings/{id}` | `SETTINGS_UPDATE` | `SystemSettingController.update` (src/main/java/com/almanara/edms/settings/controller/SystemSettingController.java:58) |
| DELETE | `/api/v1/settings/{id}/purge` | `SYSTEM_SETTING_PURGE` | `SystemSettingController.purge` (src/main/java/com/almanara/edms/settings/controller/SystemSettingController.java:82) |

## shipment

Shipments (incl. containers, government files, Spec 011 selection and custom values).

| Method | Path | Authority | Handler (file:line of the Java method declaration) |
|---|---|---|---|
| GET | `/api/v1/containers` | `SHIPMENT_READ` | `ContainerController.list` (src/main/java/com/almanara/edms/shipment/controller/ContainerController.java:34) |
| POST | `/api/v1/containers` | `SHIPMENT_CREATE` | `ContainerController.create` (src/main/java/com/almanara/edms/shipment/controller/ContainerController.java:51) |
| GET | `/api/v1/containers/deleted` | `SHIPMENT_VIEW_DELETED` | `ContainerController.listDeleted` (src/main/java/com/almanara/edms/shipment/controller/ContainerController.java:72) |
| DELETE | `/api/v1/containers/{id}` | `SHIPMENT_DELETE` | `ContainerController.delete` (src/main/java/com/almanara/edms/shipment/controller/ContainerController.java:65) |
| GET | `/api/v1/containers/{id}` | `SHIPMENT_READ` | `ContainerController.getById` (src/main/java/com/almanara/edms/shipment/controller/ContainerController.java:44) |
| PUT | `/api/v1/containers/{id}` | `SHIPMENT_UPDATE` | `ContainerController.update` (src/main/java/com/almanara/edms/shipment/controller/ContainerController.java:58) |
| DELETE | `/api/v1/containers/{id}/purge` | `SHIPMENT_PURGE` | `ContainerController.purge` (src/main/java/com/almanara/edms/shipment/controller/ContainerController.java:82) |
| GET | `/api/v1/shipments` | `SHIPMENT_READ` | `ShipmentController.list` (src/main/java/com/almanara/edms/shipment/controller/ShipmentController.java:36) |
| POST | `/api/v1/shipments` | `SHIPMENT_CREATE and (#request.documentIds() == null or #request.documentIds().isEmpty() or (DOCUMENT_UPDATE and SHIPMENT_READ))` | `ShipmentController.create` (src/main/java/com/almanara/edms/shipment/controller/ShipmentController.java:54) |
| GET | `/api/v1/shipments/deleted` | `SHIPMENT_VIEW_DELETED` | `ShipmentController.listDeleted` (src/main/java/com/almanara/edms/shipment/controller/ShipmentController.java:78) |
| DELETE | `/api/v1/shipments/{id}` | `SHIPMENT_DELETE` | `ShipmentController.delete` (src/main/java/com/almanara/edms/shipment/controller/ShipmentController.java:71) |
| GET | `/api/v1/shipments/{id}` | `SHIPMENT_READ` | `ShipmentController.getById` (src/main/java/com/almanara/edms/shipment/controller/ShipmentController.java:46) |
| PUT | `/api/v1/shipments/{id}` | `SHIPMENT_UPDATE and (#request.documentIds() == null or (DOCUMENT_UPDATE and SHIPMENT_READ))` | `ShipmentController.update` (src/main/java/com/almanara/edms/shipment/controller/ShipmentController.java:63) |
| DELETE | `/api/v1/shipments/{id}/documents/{documentId}` | `SHIPMENT_UPDATE and DOCUMENT_UPDATE and SHIPMENT_READ` | `ShipmentController.removeDocument` (src/main/java/com/almanara/edms/shipment/controller/ShipmentController.java:110) |
| POST | `/api/v1/shipments/{id}/documents/{documentId}` | `SHIPMENT_UPDATE and DOCUMENT_UPDATE and SHIPMENT_READ` | `ShipmentController.addDocument` (src/main/java/com/almanara/edms/shipment/controller/ShipmentController.java:100) |
| DELETE | `/api/v1/shipments/{id}/purge` | `SHIPMENT_PURGE` | `ShipmentController.purge` (src/main/java/com/almanara/edms/shipment/controller/ShipmentController.java:88) |
| PATCH | `/api/v1/shipments/{id}/status` | `SHIPMENT_UPDATE` | `ShipmentController.changeStatus` (src/main/java/com/almanara/edms/shipment/controller/ShipmentController.java:94) |
| GET | `/api/v1/shipments/{shipmentId}/custom-values` | `SHIPMENT_READ` | `ShipmentCustomValuesController.get` (src/main/java/com/almanara/edms/shipment/controller/ShipmentCustomValuesController.java:33) |
| PUT | `/api/v1/shipments/{shipmentId}/custom-values` | `SHIPMENT_UPDATE` | `ShipmentCustomValuesController.replace` (src/main/java/com/almanara/edms/shipment/controller/ShipmentCustomValuesController.java:39) |
| DELETE | `/api/v1/shipments/{shipmentId}/document-selection` | `SHIPMENT_UPDATE` | `ShipmentDocumentSelectionController.reset` (src/main/java/com/almanara/edms/shipment/controller/ShipmentDocumentSelectionController.java:53) |
| GET | `/api/v1/shipments/{shipmentId}/document-selection` | `SHIPMENT_READ` | `ShipmentDocumentSelectionController.get` (src/main/java/com/almanara/edms/shipment/controller/ShipmentDocumentSelectionController.java:39) |
| PUT | `/api/v1/shipments/{shipmentId}/document-selection` | `SHIPMENT_UPDATE` | `ShipmentDocumentSelectionController.replace` (src/main/java/com/almanara/edms/shipment/controller/ShipmentDocumentSelectionController.java:46) |
| GET | `/api/v1/shipments/{shipmentId}/government-files` | `SHIPMENT_READ` | `GovernmentFileController.list` (src/main/java/com/almanara/edms/shipment/controller/GovernmentFileController.java:45) |
| POST | `/api/v1/shipments/{shipmentId}/government-files` | `SHIPMENT_UPDATE` | `GovernmentFileController.uploadFile` (src/main/java/com/almanara/edms/shipment/controller/GovernmentFileController.java:63) |
| POST | `/api/v1/shipments/{shipmentId}/government-files/create` | `SHIPMENT_CREATE` | `GovernmentFileController.create` (src/main/java/com/almanara/edms/shipment/controller/GovernmentFileController.java:39) |
| GET | `/api/v1/shipments/{shipmentId}/government-files/deleted` | `SHIPMENT_VIEW_DELETED` | `GovernmentFileController.listDeleted` (src/main/java/com/almanara/edms/shipment/controller/GovernmentFileController.java:105) |
| GET | `/api/v1/shipments/{shipmentId}/government-files/filtered` | `SHIPMENT_READ` | `GovernmentFileController.listFiltered` (src/main/java/com/almanara/edms/shipment/controller/GovernmentFileController.java:55) |
| GET | `/api/v1/shipments/{shipmentId}/government-files/{fileId}/download` | `SHIPMENT_READ` | `GovernmentFileController.downloadFile` (src/main/java/com/almanara/edms/shipment/controller/GovernmentFileController.java:73) |
| DELETE | `/api/v1/shipments/{shipmentId}/government-files/{id}` | `SHIPMENT_DELETE` | `GovernmentFileController.delete` (src/main/java/com/almanara/edms/shipment/controller/GovernmentFileController.java:98) |
| GET | `/api/v1/shipments/{shipmentId}/government-files/{id}` | `SHIPMENT_READ` | `GovernmentFileController.getById` (src/main/java/com/almanara/edms/shipment/controller/GovernmentFileController.java:83) |
| PUT | `/api/v1/shipments/{shipmentId}/government-files/{id}` | `SHIPMENT_UPDATE` | `GovernmentFileController.update` (src/main/java/com/almanara/edms/shipment/controller/GovernmentFileController.java:90) |
| DELETE | `/api/v1/shipments/{shipmentId}/government-files/{id}/purge` | `SHIPMENT_PURGE` | `GovernmentFileController.purge` (src/main/java/com/almanara/edms/shipment/controller/GovernmentFileController.java:114) |

## shippingline

Shipping lines.

| Method | Path | Authority | Handler (file:line of the Java method declaration) |
|---|---|---|---|
| GET | `/api/v1/shipping-lines` | `SHIPPING_LINE_READ` | `ShippingLineController.list` (src/main/java/com/almanara/edms/shippingline/ShippingLineController.java:34) |
| POST | `/api/v1/shipping-lines` | `SHIPPING_LINE_CREATE` | `ShippingLineController.create` (src/main/java/com/almanara/edms/shippingline/ShippingLineController.java:51) |
| GET | `/api/v1/shipping-lines/deleted` | `SHIPPING_LINE_VIEW_DELETED` | `ShippingLineController.listDeleted` (src/main/java/com/almanara/edms/shippingline/ShippingLineController.java:72) |
| DELETE | `/api/v1/shipping-lines/{id}` | `SHIPPING_LINE_DELETE` | `ShippingLineController.delete` (src/main/java/com/almanara/edms/shippingline/ShippingLineController.java:65) |
| GET | `/api/v1/shipping-lines/{id}` | `SHIPPING_LINE_READ` | `ShippingLineController.getById` (src/main/java/com/almanara/edms/shippingline/ShippingLineController.java:44) |
| PUT | `/api/v1/shipping-lines/{id}` | `SHIPPING_LINE_UPDATE` | `ShippingLineController.update` (src/main/java/com/almanara/edms/shippingline/ShippingLineController.java:58) |
| DELETE | `/api/v1/shipping-lines/{id}/purge` | `SHIPPING_LINE_PURGE` | `ShippingLineController.purge` (src/main/java/com/almanara/edms/shippingline/ShippingLineController.java:82) |

## shippingmark

Shipping marks.

| Method | Path | Authority | Handler (file:line of the Java method declaration) |
|---|---|---|---|
| GET | `/api/v1/shipping-marks` | `SHIPPING_MARK_READ` | `ShippingMarkTemplateController.list` (src/main/java/com/almanara/edms/shippingmark/ShippingMarkTemplateController.java:34) |
| POST | `/api/v1/shipping-marks` | `SHIPPING_MARK_CREATE` | `ShippingMarkTemplateController.create` (src/main/java/com/almanara/edms/shippingmark/ShippingMarkTemplateController.java:51) |
| GET | `/api/v1/shipping-marks/deleted` | `SHIPPING_MARK_VIEW_DELETED` | `ShippingMarkTemplateController.listDeleted` (src/main/java/com/almanara/edms/shippingmark/ShippingMarkTemplateController.java:72) |
| DELETE | `/api/v1/shipping-marks/{id}` | `SHIPPING_MARK_DELETE` | `ShippingMarkTemplateController.delete` (src/main/java/com/almanara/edms/shippingmark/ShippingMarkTemplateController.java:65) |
| GET | `/api/v1/shipping-marks/{id}` | `SHIPPING_MARK_READ` | `ShippingMarkTemplateController.getById` (src/main/java/com/almanara/edms/shippingmark/ShippingMarkTemplateController.java:44) |
| PUT | `/api/v1/shipping-marks/{id}` | `SHIPPING_MARK_UPDATE` | `ShippingMarkTemplateController.update` (src/main/java/com/almanara/edms/shippingmark/ShippingMarkTemplateController.java:58) |
| DELETE | `/api/v1/shipping-marks/{id}/purge` | `SHIPPING_MARK_PURGE` | `ShippingMarkTemplateController.purge` (src/main/java/com/almanara/edms/shippingmark/ShippingMarkTemplateController.java:82) |

## shippingterm

Shipping terms.

| Method | Path | Authority | Handler (file:line of the Java method declaration) |
|---|---|---|---|
| GET | `/api/v1/shipping-terms` | `SHIPPING_TERM_READ` | `ShippingTermController.list` (src/main/java/com/almanara/edms/shippingterm/ShippingTermController.java:34) |
| POST | `/api/v1/shipping-terms` | `SHIPPING_TERM_CREATE` | `ShippingTermController.create` (src/main/java/com/almanara/edms/shippingterm/ShippingTermController.java:51) |
| GET | `/api/v1/shipping-terms/deleted` | `SHIPPING_TERM_VIEW_DELETED` | `ShippingTermController.listDeleted` (src/main/java/com/almanara/edms/shippingterm/ShippingTermController.java:73) |
| DELETE | `/api/v1/shipping-terms/{id}` | `SHIPPING_TERM_DELETE` | `ShippingTermController.delete` (src/main/java/com/almanara/edms/shippingterm/ShippingTermController.java:66) |
| GET | `/api/v1/shipping-terms/{id}` | `SHIPPING_TERM_READ` | `ShippingTermController.getById` (src/main/java/com/almanara/edms/shippingterm/ShippingTermController.java:44) |
| PUT | `/api/v1/shipping-terms/{id}` | `SHIPPING_TERM_UPDATE` | `ShippingTermController.update` (src/main/java/com/almanara/edms/shippingterm/ShippingTermController.java:58) |
| DELETE | `/api/v1/shipping-terms/{id}/purge` | `SHIPPING_TERM_PURGE` | `ShippingTermController.purge` (src/main/java/com/almanara/edms/shippingterm/ShippingTermController.java:83) |

## standardclause

Standard clauses.

| Method | Path | Authority | Handler (file:line of the Java method declaration) |
|---|---|---|---|
| GET | `/api/v1/standard-clauses` | `STANDARD_CLAUSE_READ` | `StandardClauseController.list` (src/main/java/com/almanara/edms/standardclause/StandardClauseController.java:34) |
| POST | `/api/v1/standard-clauses` | `STANDARD_CLAUSE_CREATE` | `StandardClauseController.create` (src/main/java/com/almanara/edms/standardclause/StandardClauseController.java:51) |
| GET | `/api/v1/standard-clauses/deleted` | `STANDARD_CLAUSE_VIEW_DELETED` | `StandardClauseController.listDeleted` (src/main/java/com/almanara/edms/standardclause/StandardClauseController.java:72) |
| DELETE | `/api/v1/standard-clauses/{id}` | `STANDARD_CLAUSE_DELETE` | `StandardClauseController.delete` (src/main/java/com/almanara/edms/standardclause/StandardClauseController.java:65) |
| GET | `/api/v1/standard-clauses/{id}` | `STANDARD_CLAUSE_READ` | `StandardClauseController.getById` (src/main/java/com/almanara/edms/standardclause/StandardClauseController.java:44) |
| PUT | `/api/v1/standard-clauses/{id}` | `STANDARD_CLAUSE_UPDATE` | `StandardClauseController.update` (src/main/java/com/almanara/edms/standardclause/StandardClauseController.java:58) |
| DELETE | `/api/v1/standard-clauses/{id}/purge` | `STANDARD_CLAUSE_PURGE` | `StandardClauseController.purge` (src/main/java/com/almanara/edms/standardclause/StandardClauseController.java:82) |

## supplier

Suppliers.

| Method | Path | Authority | Handler (file:line of the Java method declaration) |
|---|---|---|---|
| GET | `/api/v1/suppliers` | `SUPPLIER_READ` | `SupplierController.list` (src/main/java/com/almanara/edms/supplier/SupplierController.java:34) |
| POST | `/api/v1/suppliers` | `SUPPLIER_CREATE` | `SupplierController.create` (src/main/java/com/almanara/edms/supplier/SupplierController.java:51) |
| GET | `/api/v1/suppliers/deleted` | `SUPPLIER_VIEW_DELETED` | `SupplierController.listDeleted` (src/main/java/com/almanara/edms/supplier/SupplierController.java:72) |
| DELETE | `/api/v1/suppliers/{id}` | `SUPPLIER_DELETE` | `SupplierController.delete` (src/main/java/com/almanara/edms/supplier/SupplierController.java:65) |
| GET | `/api/v1/suppliers/{id}` | `SUPPLIER_READ` | `SupplierController.getById` (src/main/java/com/almanara/edms/supplier/SupplierController.java:44) |
| PUT | `/api/v1/suppliers/{id}` | `SUPPLIER_UPDATE` | `SupplierController.update` (src/main/java/com/almanara/edms/supplier/SupplierController.java:58) |
| DELETE | `/api/v1/suppliers/{id}/purge` | `SUPPLIER_PURGE` | `SupplierController.purge` (src/main/java/com/almanara/edms/supplier/SupplierController.java:82) |

## unitofmeasure

Units of measure.

| Method | Path | Authority | Handler (file:line of the Java method declaration) |
|---|---|---|---|
| GET | `/api/v1/units-of-measure` | `UNIT_OF_MEASURE_READ` | `UnitOfMeasureController.list` (src/main/java/com/almanara/edms/unitofmeasure/UnitOfMeasureController.java:34) |
| POST | `/api/v1/units-of-measure` | `UNIT_OF_MEASURE_CREATE` | `UnitOfMeasureController.create` (src/main/java/com/almanara/edms/unitofmeasure/UnitOfMeasureController.java:51) |
| GET | `/api/v1/units-of-measure/deleted` | `UNIT_OF_MEASURE_VIEW_DELETED` | `UnitOfMeasureController.listDeleted` (src/main/java/com/almanara/edms/unitofmeasure/UnitOfMeasureController.java:72) |
| DELETE | `/api/v1/units-of-measure/{id}` | `UNIT_OF_MEASURE_DELETE` | `UnitOfMeasureController.delete` (src/main/java/com/almanara/edms/unitofmeasure/UnitOfMeasureController.java:65) |
| GET | `/api/v1/units-of-measure/{id}` | `UNIT_OF_MEASURE_READ` | `UnitOfMeasureController.getById` (src/main/java/com/almanara/edms/unitofmeasure/UnitOfMeasureController.java:44) |
| PUT | `/api/v1/units-of-measure/{id}` | `UNIT_OF_MEASURE_UPDATE` | `UnitOfMeasureController.update` (src/main/java/com/almanara/edms/unitofmeasure/UnitOfMeasureController.java:58) |
| DELETE | `/api/v1/units-of-measure/{id}/purge` | `UNIT_OF_MEASURE_PURGE` | `UnitOfMeasureController.purge` (src/main/java/com/almanara/edms/unitofmeasure/UnitOfMeasureController.java:82) |
