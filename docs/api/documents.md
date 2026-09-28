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

Numbering uses the calendar date in `NUMBERING_TIME_ZONE` (default `UTC`). Set
the same timezone on every application replica, for example `Africa/Cairo`.

| Reset policy | Number format (prefix `ALM`, suffix `CI`, padding 6) | Counter behavior |
|---|---|---|
| `NEVER` | `ALMCI000001` | Continues across month/year boundaries |
| `YEARLY` | `ALMCI27000001` | Restarts at `sequenceStart` on the first allocation of 2027 |
| `MONTHLY` | `ALMCI202701000001` | Restarts at `sequenceStart` on the first allocation of January 2027 |

Allocation locks one configuration row and stores its period and last allocated
sequence in the same transaction. Formatting does not increment the number again.
The database's unique document-number constraint remains a final safeguard;
different document types should use distinct prefixes/suffixes.

Once a number has been allocated, updates cannot change the document type,
prefix, suffix, padding, starting number or reset policy. An unchanged update is
allowed; omitted optional settings retain their existing values. Create a new
document type with a distinct prefix for a new numbering series. The allocator
rejects a move to an earlier calendar period instead of reusing old numbers.

**Upgrading existing installations:** V12 reconciles the old counter (which
formatted one more than the stored value) with matching saved document numbers,
including deleted documents. Its first allocation adopts the current period
without resetting the counter. The first subsequent period change performs the
normal reset. Monthly numbers now include `YYYYMM`; existing document numbers
are never rewritten. Stop all old application instances before applying V12 and
deploy all instances with the new allocator together; mixed versions use
incompatible counter semantics. Keep the chosen timezone stable after rollout.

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
