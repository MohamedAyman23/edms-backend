# Test inventory

Generated on 2026-10-19 (counts refreshed 2026-10-21 from EV-R20-11) from the working tree (branch `main`, HEAD `5f54fab` plus uncommitted work) by reading the source and by migrating a disposable Testcontainers PostgreSQL 16 database to V32 (the deployed chain). Regenerate rather than hand-edit; status legend in [the documentation index](../DOCUMENTATION-INDEX.md#status-legend).

Source: the surefire reports of the final O1 main required suite, Spec 011 evidence **EV-R20-11** (2026-10-21T11:42:56 to 12:01:55+03:00, exit 0): **279 classes, 2678 tests, 0 failures, 0 errors, 0 skipped** (EV-R18-14 had 275 / 2592; the fourteenth and fifteenth sessions added E2eFindingsRegressionIT 21, EntityMapperNotNullUpdateGuardTest 51, StorageObjectNotFoundTest 5, TemplateVersionPublishFileCheckTest 3, and 2 DocumentGenerationConsumerTest, 1 PasswordResetServiceTest and 3 ShipmentChildWriteCacheEvictionTest tests (E2E-F1..F13); EV-R15-8 had 274 / 2580 and EV-R13-16 270 / 2539; the eighth session added RoleServiceNeverOnboardableTest 14, PermissionCatalogueConsistencyPostgresTest 7, LibreOfficeTimeoutPropertyTest 11 and one EmployeeServiceRoleGrantTest test; the ninth session PermissionServiceSystemNameTest 7 and one more EmployeeServiceRoleGrantTest test; the tenth and eleventh sessions PermissionRenameGrantLockPostgresTest 2 and 9 tests in six existing classes; the twelfth session one ShipmentBulkGenerationIT test), including the `*IT` full-stack classes on throwaway containers. The 11 parked classes (125 tests, EV-R13-17) are outside v1 and not listed. A class whose name ends in "Postgres" + "Test" runs on a disposable PostgreSQL 16 (Testcontainers); `IT` runs the whole application over HTTP.

| Area | Classes | Tests |
|---|---|---|
| [audit](#audit) | 10 | 44 |
| [common](#common) | 24 | 226 |
| [customer](#customer) | 1 | 5 |
| [document.engine](#documentengine) | 91 | 983 |
| [document.generated](#documentgenerated) | 17 | 287 |
| [document.numbering](#documentnumbering) | 5 | 40 |
| [document.selection](#documentselection) | 9 | 149 |
| [document.signature](#documentsignature) | 3 | 24 |
| [document.template](#documenttemplate) | 12 | 128 |
| [document.type](#documenttype) | 9 | 73 |
| [email](#email) | 17 | 182 |
| [evidence](#evidence) | 2 | 12 |
| [file](#file) | 3 | 17 |
| [finance.document](#financedocument) | 1 | 5 |
| [finance.settings](#financesettings) | 3 | 17 |
| [finance.summary](#financesummary) | 1 | 5 |
| [hr](#hr) | 5 | 15 |
| [migration](#migration) | 5 | 58 |
| [order](#order) | 6 | 42 |
| [partner](#partner) | 2 | 19 |
| [product](#product) | 2 | 13 |
| [security](#security) | 30 | 139 |
| [shipment](#shipment) | 20 | 192 |
| [support](#support) | 1 | 3 |

## audit

| Class | Package | Tests |
|---|---|---|
| `AuditLogSecretCleanupPostgresTest` | audit | 2 |
| `AuditLogServiceSerializationFailureTest` | audit | 4 |
| `AuditTransactionPostgresTest` | audit | 4 |
| `CrudAuditIT` | audit | 3 |
| `RefreshTokenReuseAuditPostgresTest` | audit | 2 |
| `SecurityEventAuditTest` | audit | 11 |
| `AuditAspectSnapshotTest` | audit.aspect | 5 |
| `EntityAuditSnapshotTest` | audit.aspect | 4 |
| `AuditLogServiceIdentityTest` | audit.service | 4 |
| `AuditLogServiceRedactionTest` | audit.service | 5 |

## common

| Class | Package | Tests |
|---|---|---|
| `ListCacheKeyTest` | common.cache | 13 |
| `ActuatorAuthorizationTest` | common.config | 5 |
| `JacksonNumericStringCveTest` | common.config | 3 |
| `SecurityConfigurationPropertiesTest` | common.config | 5 |
| `EntityMapperNotNullUpdateGuardTest` | common.dto | 51 |
| `LockNotAvailableClassifierTest` | common.exception | 30 |
| `LockNotAvailablePostgresTest` | common.exception | 5 |
| `UniqueIndexViolationsTest` | common.exception | 9 |
| `GenericSpecificationBuilderTest` | common.filter | 6 |
| `RelationFilterFlowPostgresTest` | common.filter | 5 |
| `OutboxFailurePersistencePostgresTest` | common.outbox.service | 6 |
| `OutboxFastPathAsyncTest` | common.outbox.service | 5 |
| `OutboxFastPathTest` | common.outbox.service | 7 |
| `OutboxMessagePublisherConfirmTest` | common.outbox.service | 14 |
| `OutboxPublisherRabbitConfirmTest` | common.outbox.service | 3 |
| `ControllerAuthorizationGuardTest` | common.web | 4 |
| `CrudEndpointAuthorizationTest` | common.web | 5 |
| `E2eFindingsRegressionIT` | common.web | 21 |
| `GlobalExceptionHandlerAuthTest` | common.web | 8 |
| `GlobalExceptionHandlerLeakTest` | common.web | 5 |
| `GlobalExceptionHandlerPartnerEmailConflictTest` | common.web | 7 |
| `GlobalExceptionHandlerTest` | common.web | 4 |
| `GlobalExceptionHandlerTypeMismatchTest` | common.web | 4 |
| `GlobalExceptionHandlerUploadTest` | common.web | 1 |

## customer

| Class | Package | Tests |
|---|---|---|
| `CustomerEmailLookupPostgresTest` | customer | 5 |

## document.engine

| Class | Package | Tests |
|---|---|---|
| `BulkGenerationReconciliationTest` | document.engine.controller | 25 |
| `DocumentGenerationControllerRequeueTest` | document.engine.controller | 10 |
| `DocumentGenerationControllerRoutingTest` | document.engine.controller | 2 |
| `DocumentGenerationControllerShipmentLinkTest` | document.engine.controller | 3 |
| `DocumentGenerationControllerSignatureTest` | document.engine.controller | 5 |
| `ShipmentBulkAuthorizationIT` | document.engine.controller | 3 |
| `ShipmentBulkGenerationControllerTest` | document.engine.controller | 25 |
| `ShipmentBulkGenerationIT` | document.engine.controller | 7 |
| `ShipmentBulkRetryFailedControllerTest` | document.engine.controller | 17 |
| `ChildRowsTest` | document.engine.dto | 7 |
| `BulkTransactionRunnerPostgresTest` | document.engine.ledger | 10 |
| `BulkTransactionRunnerTest` | document.engine.ledger | 3 |
| `DocumentGenerationConsumerTest` | document.engine.messaging | 17 |
| `DocumentGenerationFailureRecovererTest` | document.engine.messaging | 7 |
| `DocumentGenerationRetryFlowTest` | document.engine.messaging | 12 |
| `ExcelTemplateAnalyzerTest` | document.engine.parser | 11 |
| `WordTemplateAnalyzerTest` | document.engine.parser | 5 |
| `RelationRegistryTest` | document.engine.relation | 17 |
| `ExcelMasterDetailTest` | document.engine.renderer | 26 |
| `ExcelNestedMasterDetailTest` | document.engine.renderer | 14 |
| `ExcelSelectedDataTest` | document.engine.renderer | 11 |
| `ExcelTemplateRendererCharacterizationTest` | document.engine.renderer | 5 |
| `ExcelTemplateRendererMacroTest` | document.engine.renderer | 19 |
| `ExcelTemplateRendererMetadataTest` | document.engine.renderer | 5 |
| `ExcelTemplateRendererNumericTest` | document.engine.renderer | 6 |
| `ExcelTemplateRendererRowLimitTest` | document.engine.renderer | 5 |
| `ExcelTemplateRendererScaleTest` | document.engine.renderer | 1 |
| `ExcelTemplateRendererSumTest` | document.engine.renderer | 9 |
| `ExcelTemplateRendererTest` | document.engine.renderer | 21 |
| `ExcelTemplateRendererTokenTest` | document.engine.renderer | 14 |
| `PoiResourceLimitsTest` | document.engine.renderer | 8 |
| `TemplateResourceLimitsRenderTest` | document.engine.renderer | 12 |
| `WordDeepMasterDetailTest` | document.engine.renderer | 14 |
| `WordFileTemplateRendererTest` | document.engine.renderer | 5 |
| `WordNestedChildBlockTest` | document.engine.renderer | 19 |
| `WordRendererRobustnessTest` | document.engine.renderer | 12 |
| `WordRowCloneFidelityTest` | document.engine.renderer | 12 |
| `WordRunTextUtilTest` | document.engine.renderer | 1 |
| `WordSameTableMasterDetailTest` | document.engine.renderer | 23 |
| `WordSelectedDataTest` | document.engine.renderer | 6 |
| `BulkFailureClassifierTest` | document.engine.service | 10 |
| `BulkRequestLimiterTest` | document.engine.service | 6 |
| `BulkTransactionRunnerClassificationTest` | document.engine.service | 9 |
| `DataFetcherExcludedFieldsTest` | document.engine.service | 3 |
| `DataFetcherRelationPostgresTest` | document.engine.service | 21 |
| `DataFetcherRowOrderTest` | document.engine.service | 5 |
| `DataFetcherRowsPostgresTest` | document.engine.service | 2 |
| `DataFetcherServiceTest` | document.engine.service | 4 |
| `DocumentContextRelationsTest` | document.engine.service | 3 |
| `DocumentConversionExternalResourceTest` | document.engine.service | 3 |
| `DocumentConversionServiceTest` | document.engine.service | 10 |
| `DocumentDataLoggingTest` | document.engine.service | 2 |
| `DocumentDataResolverSharedTablesTest` | document.engine.service | 11 |
| `DocumentDataResolverShipmentTableNamesByIdTest` | document.engine.service | 4 |
| `DocumentDataResolverShipmentTablesTest` | document.engine.service | 2 |
| `DocumentDataResolverSnapshotValidationTest` | document.engine.service | 5 |
| `DocumentDataResolverTest` | document.engine.service | 2 |
| `DocumentEngineExcelOutputTest` | document.engine.service | 8 |
| `DocumentEngineReplacedFileTest` | document.engine.service | 7 |
| `DocumentEngineSelectionValidationTest` | document.engine.service | 11 |
| `DocumentEngineSignatureTest` | document.engine.service | 12 |
| `DocumentEngineUniqueKeyTest` | document.engine.service | 7 |
| `DocumentGenerationCompletionGuardTest` | document.engine.service | 29 |
| `DocumentGenerationCompletionPostgresTest` | document.engine.service | 5 |
| `DocumentLimitsConfigurationTest` | document.engine.service | 2 |
| `DocumentRowLimitTest` | document.engine.service | 4 |
| `ExternalResourceStripperTest` | document.engine.service | 10 |
| `LibreOfficeExternalImageContainerTest` | document.engine.service | 3 |
| `LibreOfficeTimeoutPropertyTest` | document.engine.service | 11 |
| `SampleDataFactoryRelationTest` | document.engine.service | 2 |
| `ShipmentBulkConcurrencyPostgresTest` | document.engine.service | 21 |
| `ShipmentBulkGenerationPostgresTest` | document.engine.service | 7 |
| `ShipmentBulkGenerationRetryTest` | document.engine.service | 47 |
| `ShipmentBulkGenerationServiceTest` | document.engine.service | 57 |
| `ShipmentBulkGenerationTransactionTest` | document.engine.service | 18 |
| `ShipmentBulkItemBoundsPostgresTest` | document.engine.service | 6 |
| `ShipmentBulkItemExecutorCreateTest` | document.engine.service | 24 |
| `ShipmentBulkItemExecutorTest` | document.engine.service | 37 |
| `ShipmentBulkLostAckPostgresTest` | document.engine.service | 4 |
| `ShipmentBulkQueryCountPostgresTest` | document.engine.service | 1 |
| `ShipmentBulkReconciliationPostgresTest` | document.engine.service | 4 |
| `ShipmentBulkRetryAllPostgresTest` | document.engine.service | 11 |
| `ShipmentBulkRetryAtomicityPostgresTest` | document.engine.service | 6 |
| `ShipmentBulkRetryFailedServiceTest` | document.engine.service | 28 |
| `ShipmentBulkRetryLostRacePostgresTest` | document.engine.service | 1 |
| `ShipmentBulkSnapshotConsistencyPostgresTest` | document.engine.service | 4 |
| `SignatureStamperExcelSizingTest` | document.engine.service | 7 |
| `SignatureStamperImageValidationTest` | document.engine.service | 6 |
| `SignatureStamperWordLocationsTest` | document.engine.service | 6 |
| `TokenReferenceTest` | document.engine.token | 20 |
| `TokenResolverTest` | document.engine.token | 21 |

## document.generated

| Class | Package | Tests |
|---|---|---|
| `GeneratedDocumentBulkGeneratedMigrationPostgresTest` | document.generated | 6 |
| `GeneratedDocumentBulkGeneratedProtectionTest` | document.generated | 6 |
| `GeneratedDocumentBulkSnapshotTest` | document.generated | 36 |
| `GeneratedDocumentCreateReadinessTest` | document.generated | 1 |
| `GeneratedDocumentLifecycleTest` | document.generated | 27 |
| `GeneratedDocumentMapperRuntimeValuesTest` | document.generated | 5 |
| `GeneratedDocumentMarkFailedTest` | document.generated | 21 |
| `GeneratedDocumentRegenerateTest` | document.generated | 35 |
| `GeneratedDocumentRequeueTest` | document.generated | 24 |
| `GeneratedDocumentRetryFailedCandidatesPostgresTest` | document.generated | 14 |
| `GeneratedDocumentServiceTest` | document.generated | 2 |
| `GeneratedDocumentStorageProtectionTest` | document.generated | 28 |
| `GeneratedDocumentSyncAuthorizationTest` | document.generated | 10 |
| `GeneratedDocumentSyncTest` | document.generated | 40 |
| `ShipmentDocumentIT` | document.generated | 3 |
| `ShipmentDocumentLinkIT` | document.generated | 18 |
| `RuntimeValuesConverterTest` | document.generated.entity | 11 |

## document.numbering

| Class | Package | Tests |
|---|---|---|
| `NumberingConfigurationTest` | document.numbering | 4 |
| `NumberingCounterRacePostgresTest` | document.numbering | 12 |
| `NumberingDeactivatedIT` | document.numbering | 4 |
| `NumberingSequencePostgresTest` | document.numbering | 8 |
| `NumberingServiceTest` | document.numbering | 12 |

## document.selection

| Class | Package | Tests |
|---|---|---|
| `DocumentDataAccessShipmentTablesTest` | document.selection | 5 |
| `DocumentDataAccessTest` | document.selection | 8 |
| `DocumentDataAccessWiringPostgresTest` | document.selection | 2 |
| `DocumentSelectionAuthorizationTest` | document.selection | 16 |
| `DocumentSelectionLifecycleTest` | document.selection | 73 |
| `DocumentSelectionRelationAuthorizationTest` | document.selection | 11 |
| `DocumentSelectionRowLimitTest` | document.selection | 5 |
| `RuntimeValuesPrecedenceTest` | document.selection | 17 |
| `ShipmentGenerationAccessTest` | document.selection | 12 |

## document.signature

| Class | Package | Tests |
|---|---|---|
| `SignatureImageValidatorTest` | document.signature.service | 14 |
| `SignatureServiceImageUploadTest` | document.signature.service | 5 |
| `SignatureServiceStampingTest` | document.signature.service | 5 |

## document.template

| Class | Package | Tests |
|---|---|---|
| `TemplateUploadIT` | document.template | 1 |
| `TemplateVersionDefinitionPostgresTest` | document.template | 2 |
| `TemplateCreationFormatRulesTest` | document.template.service | 46 |
| `TemplateMappingBlockMetadataTest` | document.template.service | 5 |
| `TemplateMappingDocumentFieldTest` | document.template.service | 5 |
| `TemplateMappingFormatNormalizationTest` | document.template.service | 1 |
| `TemplateMappingSignaturePinTest` | document.template.service | 2 |
| `TemplateMappingTempFileTest` | document.template.service | 28 |
| `TemplateServiceIdentityTest` | document.template.service | 7 |
| `TemplateStorageKeyEnforcementTest` | document.template.service | 5 |
| `TemplateStorageKeysTest` | document.template.service | 23 |
| `TemplateVersionPublishFileCheckTest` | document.template.service | 3 |

## document.type

| Class | Package | Tests |
|---|---|---|
| `DocumentTypeDefaultTemplateLoadingPostgresTest` | document.type | 1 |
| `DocumentTypeIT` | document.type | 11 |
| `DocumentTypeNumberingColumnsMigrationPostgresTest` | document.type | 2 |
| `DocumentTypeServiceNumberingTest` | document.type | 20 |
| `DocumentTypeShipmentDefaultMigrationPostgresTest` | document.type | 4 |
| `ShipmentDefaultsAuthorizationTest` | document.type | 9 |
| `ShipmentDefaultsConcurrencyPostgresTest` | document.type | 3 |
| `ShipmentDefaultsRepositoryIT` | document.type | 4 |
| `ShipmentDefaultsServiceTest` | document.type | 19 |

## email

| Class | Package | Tests |
|---|---|---|
| `PasswordResetTemplateSeedPostgresTest` | email | 2 |
| `EmailSendControllerAuthorizationTest` | email.controller | 9 |
| `EmailDeliveryContainerFactoryTest` | email.delivery | 1 |
| `EmailDeliveryFailureRecovererTest` | email.delivery | 3 |
| `EmailDeliveryRabbitTest` | email.delivery | 3 |
| `EmailDeliveryWorkerTest` | email.delivery | 7 |
| `GraphEmailSenderTest` | email.delivery | 9 |
| `EmailQueueListenerTest` | email.listener | 2 |
| `EmailPersistencePostgresTest` | email.message | 11 |
| `EmailControllerTest` | email.message.controller | 15 |
| `EmailHtmlSanitizerTest` | email.message.service | 98 |
| `EmailServiceSanitizationTest` | email.message.service | 4 |
| `JpaEmailDeliveryStoreLeaseDefaultTest` | email.message.service | 1 |
| `GraphEmailServiceAttachmentTest` | email.service | 5 |
| `GraphEmailServiceHtmlEscapingTest` | email.service | 5 |
| `GraphEmailServiceLegacyPathEscapingTest` | email.service | 4 |
| `GraphEmailServiceSenderTest` | email.service | 3 |

## evidence

| Class | Package | Tests |
|---|---|---|
| `AppDatasourceLockEvidencePostgresTest` | evidence | 5 |
| `BulkManualLockOrderPostgresTest` | evidence | 7 |

## file

| Class | Package | Tests |
|---|---|---|
| `UploadLimitTest` | file | 3 |
| `R2StorageConfigurationTest` | file.config | 9 |
| `StorageObjectNotFoundTest` | file.service | 5 |

## finance.document

| Class | Package | Tests |
|---|---|---|
| `FinancialDocumentSummaryRefreshTest` | finance.document.service | 5 |

## finance.settings

| Class | Package | Tests |
|---|---|---|
| `BaseCurrencyGuardPostgresTest` | finance.settings.service | 7 |
| `FinanceSettingsServiceBaseCurrencyTest` | finance.settings.service | 7 |
| `TableMoneyRecordProbeTest` | finance.settings.service | 3 |

## finance.summary

| Class | Package | Tests |
|---|---|---|
| `FinanceSummaryRefreshPostgresTest` | finance.summary | 5 |

## hr

| Class | Package | Tests |
|---|---|---|
| `EmployeeSensitiveAccessTest` | hr.employee.service | 3 |
| `EmployeeServiceCreateLoginTest` | hr.employee.service | 2 |
| `EmployeeServiceRoleGrantTest` | hr.employee.service | 6 |
| `EmployeeServiceStatusValidationTest` | hr.employee.service | 2 |
| `EmployeeServiceTerminationSessionTest` | hr.employee.service | 2 |

## migration

| Class | Package | Tests |
|---|---|---|
| `ComposeFlywayOverridesTest` | migration | 22 |
| `FlywayMigrationOrderPostgresTest` | migration | 5 |
| `FlywayTargetGuardTest` | migration | 25 |
| `FlywayTargetPostgresTest` | migration | 3 |
| `FlywayValidationPolicyConfigTest` | migration | 3 |

## order

| Class | Package | Tests |
|---|---|---|
| `OrderControllerCustomerIdValidationTest` | order.controller | 7 |
| `OrderControllerRoutingTest` | order.controller | 5 |
| `OrderRequestValidationTest` | order.dto | 8 |
| `OrderServiceCreateWithCustomerTest` | order.service | 2 |
| `OrderServiceMoneyTest` | order.service | 14 |
| `OrderServiceUpdateTest` | order.service | 6 |

## partner

| Class | Package | Tests |
|---|---|---|
| `PartnerEmailLookupPostgresTest` | partner | 9 |
| `PartnerEmailUniqueIndexPostgresTest` | partner | 10 |

## product

| Class | Package | Tests |
|---|---|---|
| `ProductMapperTest` | product | 7 |
| `ProductServiceUpdateTest` | product | 6 |

## security

| Class | Package | Tests |
|---|---|---|
| `SecurityRedisOutageFlowTest` | security | 5 |
| `PermissionCatalogueConsistencyPostgresTest` | security | 7 |
| `PermissionRenameGrantLockPostgresTest` | security | 2 |
| `SystemMetricsPermissionMigrationPostgresTest` | security | 2 |
| `AuthControllerErrorStatusTest` | security.controller | 4 |
| `AuthControllerThrottleTest` | security.controller | 8 |
| `UserControllerPasswordTest` | security.controller | 4 |
| `UserRequestValidationTest` | security.dto | 4 |
| `SecurityEntitySchemaValidationPostgresTest` | security.entity | 1 |
| `AuthenticationUnavailableEntryPointTest` | security.jwt | 2 |
| `JwtAuthenticationFilterTest` | security.jwt | 4 |
| `UserMapperTest` | security.mapper | 4 |
| `AppUserPrincipalTest` | security.principal | 5 |
| `PasswordResetTokenRepositoryTest` | security.repository | 2 |
| `AuthBootstrapRegistrationPostgresTest` | security.service | 2 |
| `AuthServiceLogoutTest` | security.service | 3 |
| `AuthServiceRegisterTest` | security.service | 5 |
| `LoginThrottleServiceOutageTest` | security.service | 1 |
| `LoginThrottleServiceRedisTest` | security.service | 12 |
| `LoginThrottleServiceWiringTest` | security.service | 1 |
| `PasswordResetServiceTest` | security.service | 3 |
| `RefreshTokenRevocationRacePostgresTest` | security.service | 3 |
| `RoleServicePermissionGrantTest` | security.service | 9 |
| `PermissionServiceSystemNameTest` | security.service | 9 |
| `RoleServiceNeverOnboardableTest` | security.service | 14 |
| `RoleServiceProtectionTest` | security.service | 2 |
| `UserServicePasswordTest` | security.service | 4 |
| `UserServiceRoleAssignmentTest` | security.service | 8 |
| `UserServiceStatusTest` | security.service | 8 |
| `UserServiceUpdateStatusTest` | security.service | 1 |

## shipment

| Class | Package | Tests |
|---|---|---|
| `ShipmentCarrierReferenceMigrationPostgresTest` | shipment | 1 |
| `ShipmentCustomValuesConcurrencyPostgresTest` | shipment | 2 |
| `ShipmentCustomValuesMigrationPostgresTest` | shipment | 8 |
| `ShipmentDocumentSelectionMigrationPostgresTest` | shipment | 6 |
| `ShipmentDocumentSelectionRepositoryIT` | shipment | 7 |
| `ShipmentCustomValuesAuthorizationTest` | shipment.controller | 10 |
| `ShipmentDocumentLinkAuthorizationTest` | shipment.controller | 3 |
| `ShipmentDocumentLinkConcurrencyTest` | shipment.controller | 6 |
| `ShipmentDocumentSelectionAuthorizationTest` | shipment.controller | 10 |
| `ShipmentBulkGenerationDtoValidationTest` | shipment.dto | 20 |
| `ShipmentDtosCustomValuesContractTest` | shipment.dto | 3 |
| `ShipmentMapperTest` | shipment.mapper | 6 |
| `ShipmentMapperUpdateTest` | shipment.mapper | 13 |
| `ShipmentChildWriteCacheEvictionTest` | shipment.service | 11 |
| `ShipmentCustomValuesDataLossGuardTest` | shipment.service | 6 |
| `ShipmentCustomValuesServiceTest` | shipment.service | 26 |
| `ShipmentDocumentSelectionServiceTest` | shipment.service | 32 |
| `ShipmentServiceDocumentLinksTest` | shipment.service | 12 |
| `ShipmentServiceUpdateNumberTest` | shipment.service | 4 |
| `ShipmentServiceUpdateStatusTest` | shipment.service | 6 |

## support

| Class | Package | Tests |
|---|---|---|
| `V1ChainPostgresTest` | support | 3 |
