# Request validation rules

Generated on 2026-10-19 from the request DTOs (`*Request.java`) of the working tree: every field and the Bean Validation constraints declared on it (**verified implemented**). A request that breaks a constraint is answered **400** with `ApiError.details` listing the failing fields (`MethodArgumentNotValidException`, SRS section 9). Fields without a constraint are optional at this layer; services add rules of their own (uniqueness 409, existence 404, state 409/400), described in the [SRS](SRS.md). Status legend: [index](../DOCUMENTATION-INDEX.md#status-legend).

72 request types.

| Request (path under `com.almanara.edms`) | Fields and constraints |
|---|---|
| `audit/dto/AuditLogRequest.java` | entityType [@NotBlank @Size(max = 50)]; entityId [@NotBlank @Size(max = 50)]; action [@NotBlank @Size(max = 50)]; oldValue; newValue; userId; userName [@Size(max = 100)]; ipAddress [@Size(max = 45)] |
| `bank/dto/BankRequest.java` | bankName [@NotBlank @Size(max = 200)]; accountName [@Size(max = 200)]; branch [@Size(max = 150)]; swiftCode [@Size(max = 20)]; accountNumber [@Size(max = 50)]; iban [@Size(max = 50)]; beneficiaryName [@Size(max = 200)]; currency [@NotBlank @Size(min = 3, max = 3)]; isPrimary; userStatus [@Size(max = 10)] |
| `certificatetype/dto/CertificateTypeRequest.java` | name [@NotBlank @Size(max = 150)]; description [@Size(max = 300)]; userStatus [@Size(max = 10)] |
| `company/dto/CompanyRequest.java` | companyName [@NotBlank @Size(max = 200)]; address [@Size(max = 500)]; phone [@Size(max = 50)]; email [@Size(max = 150)]; website [@Size(max = 200)]; taxRegistrationNo [@Size(max = 100)]; commercialRegistrationNo [@Size(max = 100)]; exportRegistrationNo [@Size(max = 100)]; logoUrl [@Size(max = 500)]; userStatus [@Size(max = 10)] |
| `consignee/dto/ConsigneeRequest.java` | consigneeName [@NotBlank @Size(max = 200)]; address [@Size(max = 500)]; country [@Size(max = 100)]; contactDetails [@Size(max = 300)] |
| `containertype/dto/ContainerTypeRequest.java` | code [@NotBlank @Size(max = 20)]; description [@Size(max = 200)] |
| `country/dto/CountryRequest.java` | name [@NotBlank @Size(max = 100)]; isoCode [@NotBlank @Size(max = 3)]; userStatus |
| `currency/dto/CurrencyRequest.java` | code [@NotBlank @Size(max = 3)]; name [@NotBlank @Size(max = 100)]; exchangeRate |
| `customer/dto/CustomerRequest.java` | customerCode [@Size(max = 50)]; companyName [@NotBlank @Size(max = 200)]; country [@Size(max = 100)]; city [@Size(max = 100)]; address [@Size(max = 500)]; contactPerson [@Size(max = 150)]; email [@Size(max = 150)]; phone [@Size(max = 50)]; taxNumber [@Size(max = 100)]; preferredCurrency [@Size(max = 10)]; preferredPaymentTerms [@Size(max = 100)]; preferredIncoterm [@Size(max = 10)] |
| `customsbroker/dto/CustomsBrokerRequest.java` | companyName [@NotBlank @Size(max = 200)]; contactDetails [@Size(max = 300)] |
| `document/engine/dto/DocumentGenerationRequest.java` | documentId [@NotNull]; format |
| `document/engine/dto/RequeueGenerationRequest.java` | wantsPdf; signatureId |
| `document/engine/dto/SelectionRequest.java` | tableName [@NotBlank]; rowIds [@NotNull]; fieldNames [@NotNull] |
| `document/engine/dto/UnifiedDocumentGenerationRequest.java` | documentTypeId [@NotNull]; format; selections [@NotNull @Valid]; runtimeValues; wantsPdf; signatureId; shipmentId |
| `document/generated/dto/GeneratedDocumentRequest.java` | documentNumber [@Size(max = 50)]; documentTypeId [@NotNull]; status; fileName [@Size(max = 255)]; storageKey [@Size(max = 500)]; fileSize; mimeType [@Size(max = 100)]; format [@Size(max = 10)]; runtimeValues; shipmentId |
| `document/numbering/dto/NumberingConfigurationRequest.java` | documentTypeId [@NotNull]; prefix [@NotBlank @Size(max = 10)]; suffix [@Size(max = 10)]; sequenceStart [@Min(1)]; padding [@Min(1)]; resetPolicy |
| `document/selection/dto/DocumentSelectionRequest.java` | generatedDocumentId [@NotNull]; tableName [@NotBlank @Size(max = 100)]; rowIds [@NotNull]; fieldNames [@NotNull] |
| `document/signature/dto/CreateSignatureRequest.java` | label [@NotBlank @Size(max = 100)]; defaultSignature; file [@NotNull] |
| `document/signature/dto/UpdateSignatureRequest.java` | label [@NotBlank @Size(max = 100)] |
| `document/template/dto/CreateTemplateWithVersionRequest.java` | documentTypeId [@NotNull]; name [@NotBlank @Size(max = 100)]; format [@NotBlank @Size(max = 10)]; sourceType [@NotNull]; definition; storageKey |
| `document/template/dto/DocumentTemplateRequest.java` | documentTypeId [@NotNull]; name [@NotBlank @Size(max = 100)]; description [@Size(max = 300)]; content [@NotBlank] |
| `document/template/dto/TemplateMappingRequest.java` | fileId [@NotBlank]; type [@NotBlank]; name [@NotBlank]; documentTypeId [@NotNull]; format [@NotBlank]; mappings; locationMap; blockMappings; collectionMappings; runtimeMappings; signatureId; signatureLocation |
| `document/template/dto/TemplateRequest.java` | documentTypeId [@NotNull]; name [@NotBlank @Size(max = 100)]; format [@NotBlank @Size(max = 10)] |
| `document/template/dto/TemplateVersionRequest.java` | sourceType [@NotNull]; definition; storageKey |
| `document/type/dto/DocumentTypeRequest.java` | code [@Size(max = 20)]; name [@NotBlank @Size(max = 100)]; description [@Size(max = 300)]; numberingPrefix [@Size(max = 10)]; numberingSuffix [@Size(max = 10)]; numberingPadding [@Min(1) @Max(20)]; numberingSequenceStart [@Min(1)]; resetPolicy; defaultTemplateId |
| `document/type/dto/ShipmentDefaultsRequest.java` | documentTypeIds [@NotNull @Size(min = 1, max = 50) @NotNull] |
| `email/dto/EmailTemplateRequest.java` | name [@NotBlank @Size(max = 50)]; subject [@NotBlank @Size(max = 255)]; body [@NotBlank]; description [@Size(max = 300)] |
| `email/dto/SendEmailRequest.java` | to [@NotBlank @Email]; templateName [@NotBlank]; variables [@NotNull]; documentId; format; sender |
| `email/message/dto/CreateEmailRequest.java` | to [@Valid @NotNull]; cc [@Valid @NotNull]; bcc [@Valid @NotNull]; subject [@NotBlank @Size(max = 255) @Pattern(regexp = SINGLE_LINE, message = "must be a single line")]; bodyHtml [@NotNull]; bodyText; attachments [@Valid @NotNull]; shipmentId; customerId |
| `finance/expensecategory/dto/ExpenseCategoryRequest.java` | code [@Size(max = 20)]; name [@NotBlank @Size(max = 150)]; description [@Size(max = 500)]; defaultVatRate; sortOrder |
| `finance/paymentmethod/dto/PaymentMethodRequest.java` | code [@Size(max = 20)]; name [@NotBlank @Size(max = 150)]; description [@Size(max = 500)]; requiresReference; sortOrder |
| `finance/settings/dto/FinanceSettingsRequest.java` | baseCurrency [@NotBlank @Size(min = 3, max = 3)]; fiscalYearStartMonth [@Min(1) @Max(12)]; defaultVatRate; defaultPaymentTermsDays [@Min(0)] |
| `freightforwarder/dto/FreightForwarderRequest.java` | companyName [@NotBlank @Size(max = 200)]; contactPerson [@Size(max = 150)]; email [@Size(max = 150)]; phone [@Size(max = 50)]; userStatus |
| `hr/department/dto/DepartmentRequest.java` | code [@Size(max = 20)]; name [@NotBlank @Size(max = 150)]; description [@Size(max = 500)]; managerId |
| `hr/employee/dto/EmployeeRequest.java` | employeeCode [@Size(max = 20)]; firstName [@NotBlank @Size(max = 100)]; lastName [@NotBlank @Size(max = 100)]; fullNameAr [@Size(max = 200)]; nationalId [@Size(max = 50)]; dateOfBirth; gender [@Size(max = 10)]; nationality [@Size(max = 100)]; maritalStatus [@Size(max = 20)]; phone [@Size(max = 50)]; email [@Email @Size(max = 150)]; address [@Size(max = 500)]; emergencyContactName [@Size(max = 150)]; emergencyContactPhone [@Size(max = 50)]; hireDate [@NotNull]; employmentType [@Size(max = 20)]; contractEndDate; probationEndDate; departmentId; positionId; managerId; workLocation [@Size(max = 200)]; baseSalary; salaryCurrency [@Size(max = 3)]; bankName [@Size(max = 200)]; bankAccount [@Size(max = 100)]; socialInsuranceNumber [@Size(max = 50)]; status [@Size(max = 20)]; terminationDate; terminationReason [@Size(max = 500)]; createLogin; loginUsername [@Size(max = 50)]; loginEmail [@Email @Size(max = 150)]; roleIds |
| `hr/position/dto/PositionRequest.java` | code [@Size(max = 20)]; name [@NotBlank @Size(max = 150)]; description [@Size(max = 500)]; grade [@Size(max = 20)] |
| `incoterm/dto/IncotermRequest.java` | code [@NotBlank @Size(max = 5)]; name [@NotBlank @Size(max = 150)]; userStatus |
| `inspectioncompany/dto/InspectionCompanyRequest.java` | name [@NotBlank @Size(max = 200)]; contactDetails [@Size(max = 300)]; userStatus |
| `notifyparty/dto/NotifyPartyRequest.java` | notifyPartyName [@NotBlank @Size(max = 200)]; address [@Size(max = 500)]; country [@Size(max = 100)]; contactDetails [@Size(max = 300)]; userStatus |
| `order/dto/CreateOrderWithCustomerRequest.java` | customer [@NotNull @Valid]; order [@NotNull @Valid] |
| `order/dto/OrderItemRequest.java` | productId; productName [@Size(max = 200)]; unitOfMeasure [@Size(max = 20)]; quantity [@NotNull @DecimalMin(value = "0.0001")]; unitPrice [@NotNull @DecimalMin(value = "0.0")]; discountAmount [@DecimalMin(value = "0.0")]; taxAmount [@DecimalMin(value = "0.0")]; notes [@Size(max = 1000)] |
| `order/dto/OrderRequest.java` | orderNumber [@Size(max = 50)]; customerId [@NotNull(groups = CustomerRequired.class)]; orderType [@NotNull]; currency [@NotBlank @Size(max = 10)]; notes [@Size(max = 2000)]; items [@Valid] |
| `packingtype/dto/PackingTypeRequest.java` | name [@NotBlank @Size(max = 100)]; description [@Size(max = 300)]; userStatus |
| `paymentterm/dto/PaymentTermRequest.java` | name [@NotBlank @Size(max = 150)]; description [@Size(max = 300)]; userStatus |
| `port/dto/PortRequest.java` | name [@NotBlank @Size(max = 150)]; country [@Size(max = 100)]; unlocode [@NotBlank @Size(max = 10)]; portType [@NotBlank @Size(max = 10)]; userStatus [@Size(max = 10)] |
| `product/dto/ProductRequest.java` | productCode [@Size(max = 50)]; productName [@NotBlank @Size(max = 200)]; category [@Size(max = 100)]; hsCode [@Size(max = 20)]; countryOfOrigin [@Size(max = 100)]; brand [@Size(max = 100)]; defaultPacking [@Size(max = 100)]; unitOfMeasure [@Size(max = 20)]; description [@Size(max = 1000)]; userStatus [@Size(max = 10)] |
| `productspec/dto/ProductSpecificationRequest.java` | productCode [@NotBlank @Size(max = 50)]; grade [@Size(max = 50)]; size [@Size(max = 50)]; cropYear [@Size(max = 10)]; moisture [@Size(max = 20)]; purity [@Size(max = 20)]; brokenPercent [@Size(max = 20)]; defects [@Size(max = 200)]; color [@Size(max = 50)]; brix [@Size(max = 20)]; storageTemperature [@Size(max = 50)]; userStatus [@Size(max = 10)] |
| `security/dto/ForgotPasswordRequest.java` | email [@NotBlank @Email] |
| `security/dto/LoginRequest.java` | username [@NotBlank @Size(max = 50)]; password [@NotBlank] |
| `security/dto/LogoutRequest.java` | refreshToken |
| `security/dto/PermissionRequest.java` | name [@NotBlank @Size(max = 100)]; description [@Size(max = 300)] |
| `security/dto/RefreshRequest.java` | refreshToken [@NotBlank] |
| `security/dto/RegisterRequest.java` | username [@NotBlank @Size(min = 3, max = 50)]; email [@NotBlank @Email @Size(max = 150)]; password [@NotBlank @Size(min = 8)]; fullName [@NotBlank @Size(max = 150)] |
| `security/dto/ResetPasswordRequest.java` | token [@NotBlank]; newPassword [@NotBlank @Size(min = 8)] |
| `security/dto/RolePermissionPatchRequest.java` | add; remove |
| `security/dto/RoleRequest.java` | name [@NotBlank @Size(max = 50)]; description [@Size(max = 300)]; permissionIds; hrAssignable |
| `security/dto/UserRequest.java` | username [@NotBlank @Size(min = 3, max = 50)]; email [@NotBlank @Email @Size(max = 150)]; password [@Size(min = 8)]; fullName [@NotBlank @Size(max = 150)]; userStatus; roleIds |
| `security/dto/UserStatusRequest.java` | status [@NotNull] |
| `settings/dto/SystemSettingRequest.java` | key [@NotBlank @Size(max = 100)]; value; description [@Size(max = 300)] |
| `shipment/dto/ContainerRequest.java` | shipmentId; containerNumber [@NotBlank @Size(max = 20)]; containerTypeId; sealNumber [@Size(max = 50)]; userStatus [@Size(max = 10)]; grossWeight; netWeight; volumeCbm |
| `shipment/dto/GovernmentFileRequest.java` | fileName [@NotBlank @Size(max = 255)]; fileType [@NotBlank]; description |
| `shipment/dto/ShipmentBulkGenerationRequest.java` | items [@Size(min = 1, max = 50) @DistinctDocumentTypes @NotNull @Valid] |
| `shipment/dto/ShipmentBulkItemRequest.java` | documentTypeId [@NotNull]; format [@Size(max = 10)]; wantsPdf; signatureId; runtimeValues; selections [@Valid] |
| `shipment/dto/ShipmentBulkRetryFailedRequest.java` | wantsPdf; signatureId |
| `shipment/dto/ShipmentDocumentSelectionRequest.java` | documentTypeIds [@NotNull @Size(min = 1, max = 50) @NotNull] |
| `shipment/dto/ShipmentRequest.java` | shipmentNumber [@Size(max = 50)]; customerId [@NotNull]; consigneeId; notifyPartyId; portOfLoadingId; portOfDischargeId; placeOfDelivery [@Size(max = 200)]; incotermId; shippingTermId; shippingLineId; freightForwarderId; vessel [@Size(max = 100)]; voyage [@Size(max = 50)]; blNumber [@Size(max = 100)]; bookingReference [@Size(max = 100)]; shippingDate; arrivalDate; status; notes; containers; attachContainerIds; documentIds |
| `shippingline/dto/ShippingLineRequest.java` | companyName [@NotBlank @Size(max = 200)]; contact [@Size(max = 150)]; website [@Size(max = 200)]; userStatus [@Size(max = 10)] |
| `shippingmark/dto/ShippingMarkTemplateRequest.java` | name [@NotBlank @Size(max = 150)]; customerCode [@Size(max = 50)]; content [@Size(max = 2000)]; userStatus [@Size(max = 10)] |
| `shippingterm/dto/ShippingTermRequest.java` | name [@NotBlank @Size(max = 100)]; description [@Size(max = 300)]; userStatus [@Size(max = 10)] |
| `standardclause/dto/StandardClauseRequest.java` | title [@NotBlank @Size(max = 200)]; category [@Size(max = 100)]; content [@NotBlank @Size(max = 4000)]; userStatus [@Size(max = 10)] |
| `supplier/dto/SupplierRequest.java` | supplierCode [@Size(max = 50)]; companyName [@NotBlank @Size(max = 200)]; address [@Size(max = 500)]; contactPerson [@Size(max = 150)]; phone [@Size(max = 50)]; email [@Size(max = 150)]; productsSupplied [@Size(max = 500)]; userStatus [@Size(max = 10)] |
| `unitofmeasure/dto/UnitOfMeasureRequest.java` | code [@NotBlank @Size(max = 10)]; name [@NotBlank @Size(max = 100)]; userStatus [@Size(max = 10)] |
