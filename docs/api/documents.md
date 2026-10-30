# Document Management API

All endpoints require authentication.

## Endpoints

### Document Types

| Method | Endpoint | Permission |
|--------|----------|------------|
| GET | `/api/v1/document-types` | `DOCUMENT_TYPE_READ` |
| POST | `/api/v1/document-types` | `DOCUMENT_TYPE_CREATE` |
| GET | `/api/v1/document-types/{id}` | `DOCUMENT_TYPE_READ` |
| PUT | `/api/v1/document-types/{id}` | `DOCUMENT_TYPE_UPDATE` |
| DELETE | `/api/v1/document-types/{id}` | `DOCUMENT_TYPE_DELETE` |

**Sample POST Body:**
```json
{
  "code": "CI",
  "name": "Commercial Invoice",
  "description": "Standard Commercial Invoice"
}
```

The optional numbering fields of a document type (`numberingPrefix`, `numberingSuffix`, `numberingPadding`,
`numberingSequenceStart`, `resetPolicy`, `numberingFormat`) pass through to its numbering configuration: an omitted
or blank field leaves the stored value unchanged. `numberingFormat` is `COMPACT` or `DASHED` (any other value: 400);
responses always report it (`COMPACT` when the type has no active configuration). Spec 015.

### Numbering Configuration

| Method | Endpoint | Permission |
|--------|----------|------------|
| POST | `/api/v1/numbering/configurations` | `DOCUMENT_CREATE` |
| GET | `/api/v1/numbering/configurations` | `DOCUMENT_READ` |
| PUT | `/api/v1/numbering/configurations/{id}` | `DOCUMENT_UPDATE` |
| DELETE | `/api/v1/numbering/configurations/{id}` | `DOCUMENT_DELETE` |
| POST | `/api/v1/numbering/generate/{documentTypeCode}` | `DOCUMENT_GENERATE` |

**Sample POST Body (Numbering Config):**
```json
{
  "documentTypeId": "uuid",
  "prefix": "ALM",
  "suffix": "CI",
  "sequenceStart": 1,
  "padding": 6,
  "resetPolicy": "YEARLY"
}
```

**Number format (`numberFormat`, Spec 015):** optional, `COMPACT` (default when omitted on create) or `DASHED`; on
update an omitted or blank value keeps the stored one; any other value is 400. Responses carry `numberFormat`.

| Format | MONTHLY | YEARLY | NEVER |
|---|---|---|---|
| `COMPACT` (prefix + suffix + period marker + padded sequence) | `ALMCI2610000007` | `ALMCI26000007` | `ALMCI000007` |
| `DASHED` (code, no suffix) | `CI-202610-00007` | `CI-2026-00007` | `CI-00007` |

```json
{
  "documentTypeId": "uuid",
  "prefix": "CI",
  "padding": 5,
  "resetPolicy": "MONTHLY",
  "numberFormat": "DASHED"
}
```

Rules:
- A `DASHED` code (`prefix`) is 2-10 upper-case letters or digits starting with a letter, with no suffix (400).
- Every document number fits 50 characters: COMPACT prefix + suffix + 6 + padding, DASHED code + 8 + padding (400).
- Once a series has issued a number, its prefix, suffix, padding, start, reset policy and format are fixed (409).
- A scheme that could produce the same numbers as another configuration (active or deactivated), or a DASHED code
  already used by another DASHED configuration, is refused (409).
- The monthly or yearly period comes from the server clock in `Africa/Cairo` and never moves backwards; numbers
  already held by a document (for example manual numbers) are skipped.

### Document Templates

| Method | Endpoint | Permission |
|--------|----------|------------|
| GET | `/api/v1/document-templates` | `TEMPLATE_READ` |
| POST | `/api/v1/document-templates` | `TEMPLATE_CREATE` |
| GET | `/api/v1/document-templates/{id}` | `TEMPLATE_READ` |
| PUT | `/api/v1/document-templates/{id}` | `TEMPLATE_UPDATE` |
| DELETE | `/api/v1/document-templates/{id}` | `TEMPLATE_DELETE` |

**Sample Template Content (Thymeleaf):**
```html
<!DOCTYPE html>
<html>
<head>
  <style>
    body { font-family: Arial; margin: 40px; }
    table { width: 100%; border-collapse: collapse; }
    th { background: #333; color: white; padding: 10px; }
    td { border: 1px solid #ddd; padding: 8px; }
  </style>
</head>
<body>
  <h1>Commercial Invoice</h1>
  <p>Number: <span th:text="${document.documentNumber}"></span></p>
  <div th:each="table : ${document.tables}">
    <h2 th:text="${table.tableName}"></h2>
    <table>
      <tr th:each="row : ${table.rows}">
        <td th:each="field : ${row.keySet()}" th:text="${row[field]}"></td>
      </tr>
    </table>
  </div>
</body>
</html>
```

### Generated Documents

| Method | Endpoint | Permission |
|--------|----------|------------|
| GET | `/api/v1/documents` | `DOCUMENT_READ` |
| POST | `/api/v1/documents` | `DOCUMENT_CREATE` |
| GET | `/api/v1/documents/{id}` | `DOCUMENT_READ` |
| PUT | `/api/v1/documents/{id}` | `DOCUMENT_UPDATE` |
| DELETE | `/api/v1/documents/{id}` | `DOCUMENT_DELETE` |
| GET | `/api/v1/documents/{id}/download` | `DOCUMENT_DOWNLOAD` |
| GET | `/api/v1/documents/{id}/presigned-url` | `DOCUMENT_DOWNLOAD` |
| PATCH | `/api/v1/documents/{id}/status` | `DOCUMENT_UPDATE` |
| POST | `/api/v1/documents/{id}/regenerate` | `DOCUMENT_GENERATE` |
| POST | `/api/v1/documents/generate` | `DOCUMENT_GENERATE` |

**Manual document numbers (`documentNumber` on `POST /documents`, Spec 015):** omitted or blank → the next number of
the type's configuration. A supplied number is trimmed and must contain only letters, digits, `.`, `_`, `/` and `-`,
start with a letter or digit, and have at most 50 characters. When the type has a numbering configuration, the number
must be one that configuration can produce (its exact prefix or code, a valid period, and a sequence of exactly
`padding` digits or a longer one without a leading zero). An accepted number is reserved by its document, including a
number ahead of the sequence; automatic numbering skips it (sequence at 41, manual `…-0045` → 42, 43, 44, 46). A
number already used is refused. A number returned by `POST /numbering/generate/{code}` can be used once.

**File names (Spec 015):** `GET /documents/{id}/download` answers
`Content-Disposition: attachment; filename="{documentNumber}.{extension}"` (characters other than letters, digits,
`_` and `-` become `_`) with the content type of the file's extension (`pdf`, `xlsx`, `xlsm`, `xls`, `docx`).
`GET /documents/{id}/presigned-url` returns a URL that asks the storage to answer with the same name and type.
Document responses (also the documents of a shipment) carry the read-only `downloadFileName` with that name; `fileName`
keeps its stored value (for documents generated before Spec 015 it may still be the older type-name form). E-mail
attachments queued from now on use the same name and content type (derived from the file, never from a requested
format).

**Error responses (Spec 015 additions; body `ApiError`):**

| Status | When | `message` starts with |
|---|---|---|
| 400 | Manual number with invalid characters or length | `A document number may contain only letters, digits` |
| 400 | Manual number the type's configuration cannot produce | `Document number … does not match the numbering format of this document type, for example` |
| 400 | Unknown `numberFormat` / `numberingFormat` | `Invalid number format` / `Invalid numbering format` |
| 400 | DASHED code outside the rule, DASHED with suffix, scheme over 50 characters | `A DASHED document code must` / `A DASHED numbering configuration has no suffix` / `Numbering scheme is too long` |
| 409 | Manual number already used | `Document number already exists: ` |
| 409 | The same number taken by a concurrent request | `Document number already exists` |
| 409 | Change to an issued series | `Cannot change an issued numbering series` |
| 409 | Overlapping scheme | `The numbering scheme overlaps the numbering configuration with prefix` |
| 409 | DASHED code already used | `Another DASHED numbering configuration already uses this code` |
| 409 | No number left within 50 characters | `The numbering series of document type` |

### Document Selections (Table → Row → Column)

| Method | Endpoint | Permission |
|--------|----------|------------|
| GET | `/api/v1/document-selections/by-document/{documentId}` | `DOCUMENT_READ` |
| POST | `/api/v1/document-selections/by-document/{documentId}` | `DOCUMENT_UPDATE` |
| DELETE | `/api/v1/document-selections/by-document/{documentId}` | `DOCUMENT_DELETE` |

**Sample Selection Body:**
```json
[
  {
    "generatedDocumentId": "uuid",
    "tableName": "customers",
    "rowIds": ["customer-id-1"],
    "fieldNames": ["companyName", "address", "country"]
  },
  {
    "generatedDocumentId": "uuid",
    "tableName": "products",
    "rowIds": ["product-id-1", "product-id-2"],
    "fieldNames": ["productName", "hsCode", "brand"]
  }
]
```

## Document Generation Flow

1. Create Document Type → `POST /document-types`
2. Create Numbering Config → `POST /numbering/configurations`
3. Generate Number → `POST /numbering/generate/{code}`
4. Create Template → `POST /document-templates`
5. Create Document → `POST /documents`
6. Save Selections → `POST /document-selections/by-document/{id}`
7. Generate Document → `POST /documents/generate`

## Status Flow

```
DRAFT → PENDING_APPROVAL → APPROVED → ISSUED → CANCELLED → ARCHIVED
```

---

[Back to API README](./README.md)
