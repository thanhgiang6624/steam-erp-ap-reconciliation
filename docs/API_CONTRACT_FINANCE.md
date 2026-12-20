# API & Event Contract — Circular 78 E-Invoice Gateway & 3-Way AP Reconciliation Engine

**Document ID:** `API-FIN-2026-03`  
**Project:** `project-3-ap-reconciliation` (Standalone Contract Specification)  
**Companion Specifications:** [BRD_FINANCE_COMPLIANCE.md](./BRD_FINANCE_COMPLIANCE.md) | [RECONCILIATION_RULES.md](./RECONCILIATION_RULES.md) | [USER_STORIES_AND_AC.md](./USER_STORIES_AND_AC.md) | [ERROR_CODE_CATALOG.csv](./ERROR_CODE_CATALOG.csv)

> **Conventions:** All REST JSON request/response keys use **`snake_case`** and wrap payloads inside the unified **`ApiEnvelope`** (`success`, `code`, `message`, `data` or `errors`, `timestamp` in ISO-8601 UTC `yyyy-MM-ddTHH:mm:ssZ`). All source references are relative to `project-3-ap-reconciliation/`.

---

## 1. Standard JSON Envelope & Authentication

### 1.1. Success & Error Envelopes
Both `einvoice-gateway` (`ApiEnvelope.cs`) and `ap-reconciliation-engine` (`ApiEnvelope.java`) emit identical envelope shapes:

```json
{
  "success": true,
  "code": "HEALTH_OK",
  "message": "E-Invoice Gateway is healthy.",
  "data": { "service": "einvoice-gateway", "status": "UP" },
  "timestamp": "2026-12-17T10:00:00Z"
}
```

```json
{
  "success": false,
  "code": "ERR_INVALID_XML_SIGNATURE",
  "message": "Chữ ký số XML không hợp lệ hoặc nội dung hóa đơn đã bị chỉnh sửa.",
  "errors": [
    {
      "field": "xml_signature",
      "detail": "XMLDSig signature does not cover the root invoice document."
    }
  ],
  "timestamp": "2026-12-17T10:01:00Z"
}
```

### 1.2. Internal API Key Authentication (`Service 3A`)
`InternalApiKeyMiddleware` protects every route starting with `/api/v1/` on `einvoice-gateway`:
- **Header:** `X-Internal-Api-Key: <INTERNAL_SERVICE_SECRET>` (falls back to `ODOO_API_KEY` or `InternalApiKey` configuration keys).
- **Algorithm:** `CryptographicOperations.FixedTimeEquals` to prevent timing attacks.
- **Failure Response:** `HTTP 401 Unauthorized` with `code: "ERR_UNAUTHORIZED"`.

---

## 2. Vietnam Circular 78 XML Schema Overview

Both tuition issuance and supplier XML verification adhere to the Vietnam General Department of Taxation **Circular 78/2021/TT-BTC** hierarchy (`<HDon>` root, `PBan = 2.0.1`):

```xml
<HDon>
  <DLHDon Id="HDon_0000842">          <!-- Referenced by XMLDSig URI="" or URI="#HDon..." -->
    <TTChung>                          <!-- Invoice header: PBan, THDon, KHMSHDon, KHHDon, SHDon, NLap, DVTTe, TGia -->
      <TTKhac>                         <!-- Key/value extensions: POReference, InvoiceUuid, OrderName, LookupCode -->
        <TTin><TTruong>POReference</TTruong><KDLieu>string</KDLieu><DLieu>PO-2026-0031</DLieu></TTin>
      </TTKhac>
    </TTChung>
    <NDHDon>
      <NBan><Ten>...</Ten><MST>0108889999</MST><DChi>...</DChi></NBan>
      <NMua><Ten>...</Ten><MST>0109991111</MST><DChi>...</DChi></NMua>
      <DSHHDVu>
        <HHDVu>                        <!-- STT, MHHDVu, THHDVu, DVTinh, SLuong, DGia, TSuat, ThTien, TThue, TgTien -->
        </HHDVu>
      </DSHHDVu>
      <TToan><TgTCThue>...</TgTCThue><TgTThue>...</TgTThue><TgTTTBSo>...</TgTTTBSo></TToan>
    </NDHDon>
  </DLHDon>
  <DSCKS>
    <NBan>
      <NgayKy>2026-12-11T16:45:00Z</NgayKy>
      <Signature xmlns="http://www.w3.org/2000/09/xmldsig#">...</Signature>
    </NBan>
  </DSCKS>
</HDon>
```

- **Sample artifact:** `einvoice-gateway/samples/sample-supplier-invoice.xml`.
- **Anti-XSW guard (`HasWholeDocumentReference`):** Accepts only empty `<Reference URI="">` or `<Reference URI="#HDon...">` matching `<DLHDon Id="HDon_...">` before calling `SignedXml.CheckSignature(embeddedCert, verifySignatureOnly: true)`.

---

## 3. Service 3A — `einvoice-gateway` (`.NET 8`, Port `:5001`)

### 3.1. `GET /health`
- **Auth:** None.
- **Response (`200 OK`):** `code: "HEALTH_OK"`, `data: { "service": "einvoice-gateway", "status": "UP" }`.

### 3.2. `POST /api/v1/einvoice/tuition/issue`
Generates and RSA-SHA256 XMLDSig-signs a Circular 78 tuition invoice XML to disk (`/invoices/out/{yyyy}/{MM}/{invoice_number}_signed.xml`), caching the response in Redis (`idempotency:einvoice:{key}`, TTL 24h).

- **Headers:** `Content-Type: application/json`, `X-Internal-Api-Key: <secret>`, `X-Idempotency-Key: <key>` (optional if `idempotency_key` is set in body).
- **Request Body (`TuitionInvoiceIssueRequest`):**

```json
{
  "idempotency_key": "INV-SO-2026-01042",
  "order_name": "SO-2026-01042",
  "issue_date": "2026-12-17T09:00:00Z",
  "currency": "VND",
  "buyer": {
    "buyer_name": "Nguyễn Văn Phụ Huynh",
    "student_name": "Nguyễn Minh An",
    "tax_code": "",
    "address": "Cầu Giấy, Hà Nội",
    "email": "parent@example.com"
  },
  "items": [
    {
      "line_no": 1,
      "item_code": "COURSE-ROBOTICS-L1",
      "item_name": "Khóa học Robotics Spike Prime Cấp độ 1",
      "unit": "Khóa",
      "quantity": 1,
      "unit_price": 4500000,
      "vat_rate": 0,
      "line_total": 4500000
    }
  ],
  "total_amount": 4500000
}
```

- **Success Response (`201 Created` on first call / `200 OK` on Redis replay):**

```json
{
  "success": true,
  "code": "EINVOICE_ISSUED",
  "message": "Phát hành và ký số hóa đơn điện tử thành công.",
  "data": {
    "invoice_template": "1C26TAA",
    "invoice_number": "0000128",
    "lookup_code": "TRACUU-A1B2C3D4",
    "signed_at": "2026-12-17T09:00:01Z",
    "signature_serial": "70E627F290F7DEF2",
    "xml_storage_path": "/invoices/out/2026/12/0000128_signed.xml"
  },
  "timestamp": "2026-12-17T09:00:01Z"
}
```

- **Validation Error Responses:** `400 ERR_MISSING_IDEMPOTENCY_KEY`, `400 ERR_INVALID_INVOICE_PAYLOAD` (`total_amount < 0`, `quantity <= 0`, `unit_price < 0`, `vat_rate < 0`, blank `order_name`, or empty `items`), `401 ERR_UNAUTHORIZED`.

### 3.3. `POST /api/v1/einvoice/supplier/upload-xml`
- **Headers:** `X-Internal-Api-Key: <secret>`, `Content-Type: multipart/form-data` (field `file`) or raw `application/xml` / `text/xml`.
- **Success Response (`202 Accepted`):** `code: "SUPPLIER_INVOICE_VERIFIED"`, `data` matches the exact `SupplierInvoiceEvent` JSON published to RabbitMQ (Section 5.2).
- **Error Responses:** `400 ERR_EMPTY_XML_PAYLOAD`, `401 ERR_UNAUTHORIZED`, `422 ERR_INVALID_XML_SIGNATURE` (never publishes to RabbitMQ).

### 3.4. `POST /api/v1/einvoice/supplier/sign-sample`
Signs raw unsigned supplier XML with the configured `.pfx` or in-memory RSA-2048 test CA (`CN=STEAM ERP E-Invoice Test CA, O=STEAM Vietnam, C=VN`) for E2E testing without a hardware USB token.
- **Headers:** `X-Internal-Api-Key: <secret>`, `Content-Type: multipart/form-data` (`file`) or raw `application/xml` / `text/xml`.
- **Success Response (`200 OK`):** Raw signed XML (`Content-Type: application/xml; charset=utf-8`).
- **Error Responses:** `400 ERR_EMPTY_XML_PAYLOAD`, `400 ERR_MALFORMED_XML`, `401 ERR_UNAUTHORIZED`.

---

## 4. Service 3B — `ap-reconciliation-engine` (`Java 21`, Port `:8080`)

### 4.1. `GET /health`
- **Response (`200 OK`):** `code: "HEALTH_OK"`, `data: { "service": "ap-reconciliation-engine", "status": "UP" }`.

### 4.2. `GET /api/v1/ap/reconciliations` & `GET /api/v1/ap/reconciliations/{poNumber}`
- **Envelope Codes:** `RECONCILIATIONS_LISTED` (list all, ordered by `reconciled_at DESC`) or `RECONCILIATIONS_BY_PO` (filtered by `poNumber`).
- **Sample Response (`200 OK`):**

```json
{
  "success": true,
  "code": "RECONCILIATIONS_BY_PO",
  "message": "Lấy kết quả đối soát cho PO PO-2026-0032 thành công.",
  "data": [
    {
      "reconciliation_code": "REC-20261217-A9F2",
      "invoice_uuid": "INV-XML-2026-88412",
      "invoice_number": "0000842",
      "po_number": "PO-2026-0032",
      "grn_number": "WH/IN/00046",
      "match_status": "DISCREPANCY",
      "payment_authorization": "PAYMENT_LOCKED",
      "discrepancy_details": [
        {
          "product_code": "KIT-SPIKE-PRIME",
          "reason": "QUANTITY_EXCEEDS_GRN",
          "po_qty": 10,
          "grn_qty": 8,
          "inv_qty": 10,
          "po_unit_price": 11500000,
          "inv_unit_price": 11500000,
          "detail": "Invoiced quantity (10) exceeds DONE GRN received quantity (8)"
        }
      ],
      "reconciled_at": "2026-12-17T10:05:12Z"
    }
  ],
  "timestamp": "2026-12-17T10:05:20Z"
}
```

### 4.3. `GET /api/v1/ap/audit-logs`
- **Envelope Code:** `AUDIT_LOGS_LISTED` (ordered by `id ASC`).
- **Item Fields:** `id`, `audit_code`, `entity_type`, `reference_number`, `action`, `snapshot_before`, `snapshot_after`, `previous_hash`, `current_hash`, `created_at`.

### 4.4. `GET /api/v1/ap/audit-logs/verify-chain`
Recomputes every SHA-256 hash sequentially from `GENESIS_0000...0000` using canonical JSONB normalization (`TreeMap` key ordering + `BigDecimal.stripTrailingZeros().toPlainString()`).
- **Valid Response (`200 OK`, `code: "AUDIT_CHAIN_VALID"`):**

```json
{
  "success": true,
  "code": "AUDIT_CHAIN_VALID",
  "message": "All 3 immutable audit log records verified cleanly.",
  "data": {
    "valid": true,
    "total_records": 3,
    "broken_at_id": null,
    "message": "All 3 immutable audit log records verified cleanly.",
    "latest_hash": "sha256:9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08"
  },
  "timestamp": "2026-12-17T10:06:00Z"
}
```

- **Tampered Response (`200 OK`, `code: "ERR_AUDIT_CHAIN_BROKEN"`):** `data.valid = false`, `data.broken_at_id = 2`, descriptive `message`.

### 4.5. Outbound Integration Contracts (`Service 3B` → External)
- **Odoo PO/GRN Lookup:** `GET {ODOO_BASE_URL}/api/v1/erp/procurement/po-grn-summary/{po_number}` with `X-Internal-Api-Key`.
- **Odoo Callback:** `POST {ODOO_BASE_URL}/api/v1/erp/procurement/reconciliation-callback` sending `reconciliation_id`, `po_number`, `supplier_invoice_number`, `match_status`, `payment_authorization`, `discrepancies`, `audit_hash`.
- **Omnichannel Hub Alert (on `DISCREPANCY` only, non-fatal):** `POST {OMNICHANNEL_HUB_URL}/api/v1/hub/notifications/asset-maintenance` with `maintenance_type: "AP_RECONCILIATION_DISCREPANCY"`.

---

## 5. RabbitMQ Event Topology & Message Contract

### 5.1. Broker Topology (`RabbitMqPublisherService.cs` & `RabbitMqConfig.java`)

```mermaid
flowchart LR
    PUB["Service 3A: einvoice-gateway"] -->|"routing_key: invoice.supplier.verified"| EX["Topic Exchange: erp.finance.exchange"]
    EX -->|"durable binding"| Q["Queue: ap.reconciliation.invoice.queue"]
    Q --> CONS["Service 3B: ap-reconciliation-engine"]
    CONS --> DEC{"Deserializable & valid?"}
    DEC -->|"Yes"| MATCH["3-Way Match + Audit Log"]
    DEC -->|"No (defaultRequeueRejected=false)"| DLX["Direct Exchange: erp.finance.dlx"]
    DLX -->|"routing_key: invoice.supplier.failed"| DLQ["Queue: ap.reconciliation.invoice.dlq"]
```

| Broker Object | Name | Type / Key Flags | Routing Key |
| :--- | :--- | :--- | :--- |
| Primary Exchange | `erp.finance.exchange` | `topic`, durable, autoDelete=`false` | `invoice.supplier.verified` |
| Primary Queue | `ap.reconciliation.invoice.queue` | durable, `x-dead-letter-exchange=erp.finance.dlx`, `x-dead-letter-routing-key=invoice.supplier.failed` | Bound to `erp.finance.exchange` |
| Dead-Letter Exchange | `erp.finance.dlx` | `direct`, durable, autoDelete=`false` | `invoice.supplier.failed` |
| Dead-Letter Queue | `ap.reconciliation.invoice.dlq` | durable | Bound to `erp.finance.dlx` |

### 5.2. Event Payload — `invoice.supplier.verified`
Published as persistent UTF-8 JSON (`content_type = application/json`, `message_id = event_id`):

```json
{
  "event_id": "EVT-3f6a91d2-4d38-4b7f-a8c2-901234567890",
  "event_type": "invoice.supplier.verified",
  "occurred_at": "2026-12-17T10:05:00Z",
  "payload": {
    "invoice_uuid": "INV-XML-2026-88412",
    "invoice_template": "1C26TBB",
    "invoice_number": "0000842",
    "invoice_date": "2026-12-11",
    "po_reference": "PO-2026-0031",
    "seller": {
      "tax_code": "0108889999",
      "company_name": "Công ty TNHH Thiết bị Giáo dục Công nghệ Việt"
    },
    "buyer": {
      "tax_code": "0109991111",
      "company_name": "Hệ thống Đào tạo Công nghệ STEAM Việt Nam"
    },
    "signature_verification": {
      "is_valid": true,
      "certificate_serial": "70E627F290F7DEF2",
      "signed_timestamp": "2026-12-11T16:45:00Z"
    },
    "items": [
      {
        "line_no": 1,
        "product_code": "KIT-SPIKE-PRIME",
        "product_name": "Bộ Lego Education Spike Prime",
        "quantity": 10,
        "unit_price": 11500000,
        "vat_rate": 8,
        "amount_before_tax": 115000000,
        "tax_amount": 9200000,
        "total_amount": 124200000
      }
    ],
    "grand_total_before_tax": 115000000,
    "grand_total_tax": 9200000,
    "grand_total_amount": 124200000,
    "raw_xml_hash": "sha256:4b825dc642cb6eb9a060e54bf8d69288fbee4904e580778a3e1c9d7d4f2b1a0c"
  }
}
```

---

## 6. Ready-to-Run Verification Commands

### 6.1. `curl` (Bash / macOS / Linux)

```bash
# 1. Health checks
curl -s http://localhost:5001/health
curl -s http://localhost:8080/health

# 2. Issue tuition e-invoice (first call -> 201; repeat -> 200 replay)
curl -i -X POST http://localhost:5001/api/v1/einvoice/tuition/issue \
  -H "Content-Type: application/json" \
  -H "X-Internal-Api-Key: $INTERNAL_SERVICE_SECRET" \
  -H "X-Idempotency-Key: INV-SO-2026-01042" \
  -d '{"order_name":"SO-2026-01042","currency":"VND","buyer":{"buyer_name":"Nguyen Van A","student_name":"Nguyen Minh An"},"items":[{"line_no":1,"item_code":"COURSE-L1","item_name":"Robotics L1","unit":"Khoa","quantity":1,"unit_price":4500000,"vat_rate":0,"line_total":4500000}],"total_amount":4500000}'

# 3. Upload signed sample supplier invoice XML (expect 202 Accepted)
curl -i -X POST http://localhost:5001/api/v1/einvoice/supplier/upload-xml \
  -H "X-Internal-Api-Key: $INTERNAL_SERVICE_SECRET" \
  -F "file=@einvoice-gateway/samples/sample-supplier-invoice.xml"

# 4. Query reconciliations and verify SHA-256 audit chain
curl -s http://localhost:8080/api/v1/ap/reconciliations/PO-2026-0031
curl -s http://localhost:8080/api/v1/ap/audit-logs/verify-chain
```

### 6.2. PowerShell (`Invoke-RestMethod`, Windows)

```powershell
# 1. Health checks
Invoke-RestMethod -Uri "http://localhost:5001/health" -Method Get | ConvertTo-Json -Depth 5
Invoke-RestMethod -Uri "http://localhost:8080/health" -Method Get | ConvertTo-Json -Depth 5

# 2. Issue tuition e-invoice (set $env:INTERNAL_SERVICE_SECRET first)
$headers = @{
  "X-Internal-Api-Key" = $env:INTERNAL_SERVICE_SECRET
  "X-Idempotency-Key"  = "INV-SO-2026-01042"
}
$body = @{
  order_name   = "SO-2026-01042"
  currency     = "VND"
  buyer        = @{ buyer_name = "Nguyen Van A"; student_name = "Nguyen Minh An" }
  items        = @(@{ line_no = 1; item_code = "COURSE-L1"; item_name = "Robotics L1"; unit = "Khoa"; quantity = 1; unit_price = 4500000; vat_rate = 0; line_total = 4500000 })
  total_amount = 4500000
} | ConvertTo-Json -Depth 5
Invoke-RestMethod -Uri "http://localhost:5001/api/v1/einvoice/tuition/issue" -Method Post -Headers $headers -ContentType "application/json" -Body $body | ConvertTo-Json -Depth 5

# 3. Upload signed supplier XML (raw XML body)
$xml = Get-Content -Path "einvoice-gateway/samples/sample-supplier-invoice.xml" -Raw -Encoding UTF8
Invoke-RestMethod -Uri "http://localhost:5001/api/v1/einvoice/supplier/upload-xml" -Method Post -Headers @{ "X-Internal-Api-Key" = $env:INTERNAL_SERVICE_SECRET } -ContentType "application/xml" -Body $xml | ConvertTo-Json -Depth 6

# 4. Query reconciliations & verify SHA-256 audit chain
Invoke-RestMethod -Uri "http://localhost:8080/api/v1/ap/reconciliations/PO-2026-0031" -Method Get | ConvertTo-Json -Depth 6
Invoke-RestMethod -Uri "http://localhost:8080/api/v1/ap/audit-logs/verify-chain" -Method Get | ConvertTo-Json -Depth 5
```
