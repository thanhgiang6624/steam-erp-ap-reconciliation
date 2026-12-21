# 03 — API, Data, Cryptography & Error Specification

> **Role Perspective:** `[DEV cần BA viết]` — Technical Contract & Integration Specification  
> **Document ID:** `API-FIN-2026-03`  
> **Project:** `project-3-ap-reconciliation` (`einvoice-gateway` + `ap-reconciliation-engine`)  
> **Related Docs:** [01_BRD_AND_PROCESS_FLOW.md](./01_BRD_AND_PROCESS_FLOW.md) | [02_USER_STORIES_AND_AC.md](./02_USER_STORIES_AND_AC.md) | [04_RTM.csv](./04_RTM.csv) | [05_TEST_CASES.csv](./05_TEST_CASES.csv) | [06_UAT_AND_DEFECT_LOG.md](./06_UAT_AND_DEFECT_LOG.md)

> **Conventions:** All REST JSON keys use **`snake_case`** wrapped in **`ApiEnvelope`** (`success`, `code`, `message`, `data` or `errors`, `timestamp` in ISO-8601 UTC `yyyy-MM-ddTHH:mm:ssZ`).

---

## 1. Circular 78/2021/TT-BTC XML Schema (`<HDon>/<DLHDon>/<DSCKS>`)

Both Service 3A tuition issuance and supplier VAT verification follow Vietnam General Department of Taxation **Circular 78** (`PBan = 2.0.1`). Reference sample: `einvoice-gateway/samples/sample-supplier-invoice.xml`.

```xml
<?xml version="1.0" encoding="UTF-8"?>
<HDon>
  <DLHDon Id="HDon_0000842">          <!-- Must be covered by XMLDSig URI="" or URI="#HDon..." -->
    <TTChung>
      <PBan>2.0.1</PBan>
      <THDon>Hóa đơn giá trị gia tăng</THDon>
      <KHMSHDon>1</KHMSHDon>
      <KHHDon>C26TBB</KHHDon>
      <SHDon>0000842</SHDon>
      <NLap>2026-12-11</NLap>
      <DVTTe>VND</DVTTe>
      <TGia>1</TGia>
      <TTKhac>
        <TTin><TTruong>POReference</TTruong><KDLieu>string</KDLieu><DLieu>PO-2026-0031</DLieu></TTin>
        <TTin><TTruong>InvoiceUuid</TTruong><KDLieu>string</KDLieu><DLieu>INV-XML-2026-88412</DLieu></TTin>
      </TTKhac>
    </TTChung>
    <NDHDon>
      <NBan><Ten>Công ty TNHH Thiết bị Giáo dục Công nghệ Việt</Ten><MST>0108889999</MST><DChi>Cầu Giấy, Hà Nội</DChi></NBan>
      <NMua><Ten>Hệ thống Đào tạo Công nghệ STEAM Việt Nam</Ten><MST>0109991111</MST><DChi>Thanh Xuân, Hà Nội</DChi></NMua>
      <DSHHDVu>
        <HHDVu>
          <STT>1</STT>
          <MHHDVu>KIT-SPIKE-PRIME</MHHDVu>
          <THHDVu>Bộ Lego Education Spike Prime</THHDVu>
          <DVTinh>Bộ</DVTinh>
          <SLuong>10</SLuong>
          <DGia>11500000</DGia>
          <TSuat>8%</TSuat>
          <ThTien>115000000</ThTien>
          <TThue>9200000</TThue>
          <TgTien>124200000</TgTien>
        </HHDVu>
      </DSHHDVu>
      <TToan>
        <TgTCThue>115000000</TgTCThue>
        <TgTThue>9200000</TgTThue>
        <TgTTTBSo>124200000</TgTTTBSo>
      </TToan>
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

### XMLDSig & Anti-XSW Verification Rules (`XmlSigningService.cs`)
1. Compute `raw_xml_hash = "sha256:" + SHA256(rawXmlBytes).ToLowerHex()`.
2. Parse XML with `PreserveWhitespace = true` (reject malformed XML safely).
3. Locate `<Signature xmlns="http://www.w3.org/2000/09/xmldsig#">` (else `Missing XMLDSig <Signature> element.`).
4. Run `HasWholeDocumentReference(signedXml)` (`BUG-009`): accept **only** `string.IsNullOrEmpty(reference.Uri)` or `reference.Uri.StartsWith("#HDon", Ordinal)` to block XML Signature Wrapping (XSW).
5. Extract embedded `X509Certificate2` from `<KeyInfo><X509Data><X509Certificate>` and call `signedXml.CheckSignature(embeddedCert, verifySignatureOnly: true)`.
6. Failure → `HTTP 422 ERR_INVALID_XML_SIGNATURE` (never publish to `erp.finance.exchange`).

---

## 2. Database Schema (`ap_reconciliation_db`, PostgreSQL 15)

Initialized via `init-db.sql` (`CREATE EXTENSION IF NOT EXISTS "uuid-ossp";`), Hibernate JPA entities, and `ap-reconciliation-engine/src/main/resources/data.sql`.

### 2.1. Table `supplier_invoices` (`SupplierInvoice.java`)
| Column | Type | Constraints | Notes |
| :--- | :--- | :--- | :--- |
| `id` | `UUID` | `PK` | `GenerationType.UUID` |
| `invoice_uuid` | `VARCHAR(100)` | `NOT NULL UNIQUE` | Consumer deduplication key (`FR-FIN-05`) |
| `invoice_template` | `VARCHAR(50)` | nullable | e.g., `1C26TBB` |
| `invoice_number` | `VARCHAR(50)` | `NOT NULL` | 7-digit Circular 78 `SHDon` |
| `vendor_tax_code` | `VARCHAR(50)` | `NOT NULL` | Seller `MST` |
| `po_reference` | `VARCHAR(50)` | `NOT NULL` | e.g., `PO-2026-0031` |
| `grand_total_amount` | `NUMERIC(18,2)` | `NOT NULL` | `BigDecimal` |
| `raw_xml_hash` | `VARCHAR(128)` | `NOT NULL` | `sha256:...` |
| `received_at` | `TIMESTAMPTZ` | `NOT NULL` | UTC receipt timestamp |

### 2.2. Table `reconciliation_results` (`ReconciliationResult.java`)
| Column | Type | Constraints | Notes |
| :--- | :--- | :--- | :--- |
| `id` | `UUID` | `PK` | `GenerationType.UUID` |
| `reconciliation_code` | `VARCHAR(64)` | `NOT NULL UNIQUE` | e.g., `REC-20261217-A9F2` |
| `supplier_invoice_id` | `UUID` | `FK NOT NULL UNIQUE` | One-to-one with `supplier_invoices(id)` |
| `po_number` | `VARCHAR(50)` | `NOT NULL` | Indexed lookup for `/reconciliations/{poNumber}` |
| `grn_number` | `VARCHAR(255)` | nullable | Comma-joined distinct `DONE` GRN numbers |
| `match_status` | `VARCHAR(30)` | `NOT NULL` | `MATCHED` or `DISCREPANCY` |
| `payment_authorization` | `VARCHAR(30)` | `NOT NULL` | `READY_TO_PAY` or `PAYMENT_LOCKED` |
| `discrepancy_details` | `JSONB` | nullable | Array of `DiscrepancyDetailDto` objects |
| `reconciled_at` | `TIMESTAMPTZ` | `NOT NULL` | UTC timestamp |

### 2.3. Table `immutable_audit_logs` (`ImmutableAuditLog.java`)
| Column | Type | Constraints | Notes |
| :--- | :--- | :--- | :--- |
| `id` | `BIGSERIAL` | `PK` | Ordered sequentially (`ORDER BY id ASC`) |
| `audit_code` | `VARCHAR(64)` | `NOT NULL UNIQUE` | `AUD-{12-char UUID hex}` |
| `entity_type` | `VARCHAR(64)` | `NOT NULL` | e.g., `THREE_WAY_MATCHING` |
| `reference_number` | `VARCHAR(100)` | `NOT NULL` | PO / invoice reference |
| `action` | `VARCHAR(64)` | `NOT NULL` | e.g., `MATCHED` / `DISCREPANCY` |
| `snapshot_before` | `JSONB` | nullable | Canonicalized before hashing |
| `snapshot_after` | `JSONB` | nullable | Canonicalized before hashing |
| `previous_hash` | `VARCHAR(128)` | `NOT NULL` | `GENESIS_0000...` or prior `current_hash` |
| `current_hash` | `VARCHAR(128)` | `NOT NULL` | `sha256:{64-hex}` |
| `created_at` | `TIMESTAMPTZ` | `NOT NULL` | Truncated to millisecond precision |

### 2.4. PostgreSQL Append-Only Trigger (`data.sql`)
```sql
CREATE OR REPLACE FUNCTION prevent_immutable_audit_log_modification()
RETURNS TRIGGER AS $func$
BEGIN
    RAISE EXCEPTION 'immutable_audit_logs is append-only: UPDATE and DELETE operations are strictly prohibited';
END;
$func$ LANGUAGE plpgsql;

CREATE TRIGGER trg_immutable_audit_logs_append_only
    BEFORE UPDATE OR DELETE ON immutable_audit_logs
    FOR EACH ROW
    EXECUTE FUNCTION prevent_immutable_audit_log_modification();
```

---

## 3. 3-Layer Immutability & Canonical JSONB SHA-256 Hashing (`ImmutableAuditLogService.java`)

1. **Layer 1 (Repository):** `ImmutableAuditLogRepository` extends bare `Repository<ImmutableAuditLog, Long>` exposing only `save`, `findTopByOrderByIdDesc`, and `findAllByOrderByIdAsc` (no `update`/`delete` methods).
2. **Layer 2 (JPA Entity):** `@Immutable` plus `@PreUpdate` and `@PreRemove` throwing `UnsupportedOperationException`.
3. **Layer 3 (PostgreSQL Trigger):** `trg_immutable_audit_logs_append_only` rejects direct SQL `UPDATE` and `DELETE`.

### Canonical Hash Formula (`GENESIS` → `#N`)
- `GENESIS_HASH = "GENESIS_0000000000000000000000000000000000000000000000000000000000000000"`
- **JSONB Canonicalization (`BUG-008`):**
  - Sort all `Map` keys recursively via `TreeMap` + `SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS`.
  - Normalize every `BigDecimal` / `Number` via `stripTrailingZeros().toPlainString()` so `11500000` and `11500000.00` hash identically.
- **Pipe-delimited pre-image & digest:**

```text
payload = previous_hash | audit_code | entity_type | reference_number | action | canonical(snapshot_before) | canonical(snapshot_after) | created_at_epoch_ms
current_hash = "sha256:" + lowercase_hex(SHA-256(UTF-8(payload)))
```

---

## 4. Standard Envelope & Internal Authentication

### 4.1. Success & Error Envelope Shape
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

### 4.2. Internal API Key Authentication (`InternalApiKeyMiddleware.cs`)
- Applies to all `/api/v1/*` routes on Service 3A (`einvoice-gateway`).
- Reads `X-Internal-Api-Key` and compares against `INTERNAL_SERVICE_SECRET` (fallback `ODOO_API_KEY` / `InternalApiKey`) using `CryptographicOperations.FixedTimeEquals`.
- Missing, blank server secret, or mismatched key → `HTTP 401 ERR_UNAUTHORIZED`.

---

## 5. REST API Contracts

### 5.1. Service 3A — `einvoice-gateway` (`.NET 8`, `:5001`)
| Method | Path | Headers | Status Codes | Envelope Code | Notes |
| :--- | :--- | :--- | :--- | :--- | :--- |
| `GET` | `/health` | None | `200` | `HEALTH_OK` | Liveness check |
| `POST` | `/api/v1/einvoice/tuition/issue` | `X-Internal-Api-Key`, `X-Idempotency-Key` | `201`, `200`, `400`, `401` | `EINVOICE_ISSUED` | `201` created; `200` Redis replay (`idempotency:einvoice:{key}`, TTL 24h) |
| `POST` | `/api/v1/einvoice/supplier/upload-xml` | `X-Internal-Api-Key` (`multipart/form-data` or `application/xml`) | `202`, `400`, `401`, `422` | `SUPPLIER_INVOICE_VERIFIED` | Verifies XMLDSig + anti-XSW; publishes event on `202` |
| `POST` | `/api/v1/einvoice/supplier/sign-sample` | `X-Internal-Api-Key` | `200`, `400`, `401` | Raw XML response | Signs sample XML with test RSA-2048 CA |

### 5.2. Service 3B — `ap-reconciliation-engine` (`Java 21`, `:8080`)
| Method | Path | Status Codes | Envelope Code | Notes |
| :--- | :--- | :--- | :--- | :--- |
| `GET` | `/health` | `200` | `HEALTH_OK` | Liveness check |
| `GET` | `/api/v1/ap/reconciliations` | `200` | `RECONCILIATIONS_LISTED` | Ordered by `reconciled_at DESC` |
| `GET` | `/api/v1/ap/reconciliations/{poNumber}` | `200` | `RECONCILIATIONS_BY_PO` | Filtered by PO number |
| `GET` | `/api/v1/ap/audit-logs` | `200` | `AUDIT_LOGS_LISTED` | Ordered by `id ASC` |
| `GET` | `/api/v1/ap/audit-logs/verify-chain` | `200` | `AUDIT_CHAIN_VALID` / `ERR_AUDIT_CHAIN_BROKEN` | Returns `valid`, `total_records`, `broken_at_id`, `latest_hash` |

### 5.3. Outbound Integration Endpoints (Service 3B → External)
- `GET {ODOO_BASE_URL}/api/v1/erp/procurement/po-grn-summary/{po_number}` (`X-Internal-Api-Key`)
- `POST {ODOO_BASE_URL}/api/v1/erp/procurement/reconciliation-callback` (`READY_TO_PAY` or `PAYMENT_LOCKED` + `audit_hash`)
- `POST {OMNICHANNEL_HUB_URL}/api/v1/hub/notifications/asset-maintenance` (`maintenance_type: "AP_RECONCILIATION_DISCREPANCY"`, non-fatal on outage)

---

## 6. RabbitMQ Topology & Event Payload

```mermaid
flowchart LR
    PUB["Service 3A: einvoice-gateway"] -->|"invoice.supplier.verified"| EX["Topic: erp.finance.exchange"]
    EX -->|"durable binding"| Q["Queue: ap.reconciliation.invoice.queue"]
    Q --> CONS["Service 3B: ap-reconciliation-engine"]
    CONS --> DEC{"Deserializable and valid?"}
    DEC -->|"Yes"| MATCH["BR-04 3-Way Match and Audit Log"]
    DEC -->|"No (requeue=false)"| DLX["Direct: erp.finance.dlx"]
    DLX -->|"invoice.supplier.failed"| DLQ["Queue: ap.reconciliation.invoice.dlq"]
```

| Broker Object | Name | Type / Key Flags | Routing Key |
| :--- | :--- | :--- | :--- |
| Primary Exchange | `erp.finance.exchange` | `topic`, durable, `autoDelete=false` | `invoice.supplier.verified` |
| Primary Queue | `ap.reconciliation.invoice.queue` | durable, `x-dead-letter-exchange=erp.finance.dlx`, `x-dead-letter-routing-key=invoice.supplier.failed` | Bound to `erp.finance.exchange` |
| Dead-Letter Exchange | `erp.finance.dlx` | `direct`, durable, `autoDelete=false` | `invoice.supplier.failed` |
| Dead-Letter Queue | `ap.reconciliation.invoice.dlq` | durable | Bound to `erp.finance.dlx` |

### Event Payload — `invoice.supplier.verified`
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
    "seller": { "tax_code": "0108889999", "company_name": "Công ty TNHH Thiết bị Giáo dục Công nghệ Việt" },
    "buyer": { "tax_code": "0109991111", "company_name": "Hệ thống Đào tạo Công nghệ STEAM Việt Nam" },
    "signature_verification": { "is_valid": true, "certificate_serial": "70E627F290F7DEF2", "signed_timestamp": "2026-12-11T16:45:00Z" },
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

## 7. Complete Error Code & `BR-04` Discrepancy Catalog

| Code | HTTP Status | Service | Category | Trigger Condition | Resolution Guidance |
| :--- | :---: | :--- | :--- | :--- | :--- |
| `HEALTH_OK` | `200` | `3A` / `3B` | Health | `GET /health` succeeds | No action required; service is `UP` |
| `EINVOICE_ISSUED` | `201` / `200` | `3A` | Success / Replay | Signed Circular 78 XML (`201`) or Redis replay (`200`) | Return cached metadata on `200` replay |
| `SUPPLIER_INVOICE_VERIFIED` | `202` | `3A` | Success | XMLDSig valid & event published | Poll `GET /api/v1/ap/reconciliations/{poNumber}` |
| `RECONCILIATIONS_LISTED` | `200` | `3B` | Success | `GET /api/v1/ap/reconciliations` | Read-only query succeeded |
| `RECONCILIATIONS_BY_PO` | `200` | `3B` | Success | `GET /api/v1/ap/reconciliations/{poNumber}` | Read-only query succeeded |
| `AUDIT_LOGS_LISTED` | `200` | `3B` | Success | `GET /api/v1/ap/audit-logs` | Ordered append-only records returned |
| `AUDIT_CHAIN_VALID` | `200` | `3B` | Audit | Every SHA-256 link matches from `GENESIS` | Ledger integrity verified |
| `ERR_AUDIT_CHAIN_BROKEN` | `200` | `3B` | Audit | `previous_hash` mismatch or hash tamper detected | Escalate to Audit/Security; inspect `broken_at_id` |
| `ERR_UNAUTHORIZED` | `401` | `3A` | Security | Missing/invalid `X-Internal-Api-Key` or empty server secret | Send valid internal secret header |
| `ERR_MISSING_IDEMPOTENCY_KEY` | `400` | `3A` | Validation | Missing both `X-Idempotency-Key` and body `idempotency_key` | Supply deterministic key per order |
| `ERR_INVALID_INVOICE_PAYLOAD` | `400` | `3A` | Validation | Blank `order_name`, empty `items`, `total_amount < 0`, `quantity <= 0`, `unit_price < 0`, `vat_rate < 0` | Fix numeric bounds & required fields |
| `ERR_EMPTY_XML_PAYLOAD` | `400` | `3A` | Validation | Missing multipart `file` and empty request body | Send non-empty UTF-8 XML payload |
| `ERR_MALFORMED_XML` | `400` | `3A` | Validation | Invalid XML syntax on `/sign-sample` | Fix XML well-formedness |
| `ERR_INVALID_XML_SIGNATURE` | `422` | `3A` | Cryptography | Missing `<Signature>`, non-root URI (XSW), missing cert, or tampered XML | Reject invoice; request valid signed XML |
| `ERR_INTERNAL_SERVER` | `500` | `3B` | System | Unhandled exception caught by `GlobalExceptionHandler` | Check `ap-reconciliation-engine` & DB/MQ logs |
| `VENDOR_TAX_CODE_MISMATCH` | `DISCREPANCY` | `3B` | `BR-04` | `INV.seller.tax_code != PO.vendor_tax_code` | `PAYMENT_LOCKED`; verify supplier MST |
| `PRODUCT_NOT_ON_PO` | `DISCREPANCY` | `3B` | `BR-04` | Invoice `product_code` not in `PO.po_lines` | `PAYMENT_LOCKED`; amend PO or reject SKU |
| `QUANTITY_EXCEEDS_GRN` | `DISCREPANCY` | `3B` | `BR-04` | Cumulative `INV.qty > sum(DONE GRN.received_qty)` | `PAYMENT_LOCKED`; await `DONE` GRN or credit note |
| `PRICE_EXCEEDS_TOLERANCE` | `DISCREPANCY` | `3B` | `BR-04` | `\|INV.price - PO.price\| / PO.price > 0.005` (`0.5%`) | `PAYMENT_LOCKED`; require Procurement approval |
| `EMPTY_INVOICE_ITEMS` | `DISCREPANCY` | `3B` | `BR-04` | Supplier invoice contains zero line items | `PAYMENT_LOCKED`; inspect `<DSHHDVu>` nodes |

---

## 8. Verification Commands (`curl` & PowerShell)

### 8.1. `curl` (Bash / macOS / Linux)
```bash
# Health checks (Docker stack :5001/:8080; standalone demo uses :5080)
curl -s http://localhost:5001/health
curl -s http://localhost:8080/health

# Issue tuition e-invoice (first call -> 201; replay -> 200)
curl -i -X POST http://localhost:5001/api/v1/einvoice/tuition/issue \
  -H "Content-Type: application/json" \
  -H "X-Internal-Api-Key: $INTERNAL_SERVICE_SECRET" \
  -H "X-Idempotency-Key: INV-SO-2026-01042" \
  -d '{"order_name":"SO-2026-01042","currency":"VND","buyer":{"buyer_name":"Nguyen Van A","student_name":"Nguyen Minh An"},"items":[{"line_no":1,"item_code":"COURSE-L1","item_name":"Robotics L1","unit":"Khoa","quantity":1,"unit_price":4500000,"vat_rate":0,"line_total":4500000}],"total_amount":4500000}'

# Upload signed sample supplier XML (expect 202 Accepted)
curl -i -X POST http://localhost:5001/api/v1/einvoice/supplier/upload-xml \
  -H "X-Internal-Api-Key: $INTERNAL_SERVICE_SECRET" \
  -F "file=@einvoice-gateway/samples/sample-supplier-invoice.xml"

# Query reconciliations and verify SHA-256 audit chain
curl -s http://localhost:8080/api/v1/ap/reconciliations/PO-2026-0031
curl -s http://localhost:8080/api/v1/ap/audit-logs/verify-chain
```

### 8.2. PowerShell (Windows — Live Docker Stack or Standalone Demo)
```powershell
# Standalone Demo (no Docker needed: run `python demo/run_demo.py` first)
$demoKey = "demo_internal_secret_2026"
Invoke-RestMethod -Uri "http://localhost:5080/health" -Method Get | ConvertTo-Json -Depth 5
Invoke-RestMethod -Uri "http://localhost:5080/api/v1/ap/audit-logs/verify-chain" -Method Get | ConvertTo-Json -Depth 5

# Docker Stack (Service 3A :5001 & Service 3B :8080)
$headers = @{ "X-Internal-Api-Key" = $env:INTERNAL_SERVICE_SECRET; "X-Idempotency-Key" = "INV-SO-2026-01042" }
$body = @{
  order_name   = "SO-2026-01042"
  currency     = "VND"
  buyer        = @{ buyer_name = "Nguyen Van A"; student_name = "Nguyen Minh An" }
  items        = @(@{ line_no = 1; item_code = "COURSE-L1"; item_name = "Robotics L1"; unit = "Khoa"; quantity = 1; unit_price = 4500000; vat_rate = 0; line_total = 4500000 })
  total_amount = 4500000
} | ConvertTo-Json -Depth 5
Invoke-RestMethod -Uri "http://localhost:5001/api/v1/einvoice/tuition/issue" -Method Post -Headers $headers -ContentType "application/json" -Body $body | ConvertTo-Json -Depth 5

$xml = Get-Content -Path "einvoice-gateway/samples/sample-supplier-invoice.xml" -Raw -Encoding UTF8
Invoke-RestMethod -Uri "http://localhost:5001/api/v1/einvoice/supplier/upload-xml" -Method Post -Headers @{ "X-Internal-Api-Key" = $env:INTERNAL_SERVICE_SECRET } -ContentType "application/xml" -Body $xml | ConvertTo-Json -Depth 6
```
