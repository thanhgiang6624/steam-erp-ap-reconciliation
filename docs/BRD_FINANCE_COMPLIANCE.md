# BRD_FINANCE_COMPLIANCE — Business Requirements Document (Circular 78 E-Invoice & 3-Way AP Reconciliation)

**Document ID:** BRD-FIN-2026-03  
**Project:** Project 3 — E-Invoice Gateway (`einvoice-gateway`) & 3-Way AP Reconciliation Engine (`ap-reconciliation-engine`)  
**Role Context:** Financial Systems Business Analyst (BA × DEV × TEST)  
**Compliance Baseline:** Vietnam Circular 78/2021/TT-BTC (E-Invoice XML Schema & XMLDSig), Internal AP Control Policy BR-04, Tamper-Evident Audit Logging  

---

## 1. Executive Summary & Business Problem

In a multi-branch STEAM Education & EdTech enterprise, tuition billing and STEM equipment procurement (robotics kits, lab hardware) generate high-frequency financial transactions across ERP, banking/payment gateways, warehouse receipts, and external tax authorities. Manual handling exposes the organization to four critical financial and compliance risks:

1. **Regulatory Non-Compliance (Circular 78/2021/TT-BTC):** Tuition invoices and B2B VAT invoices must conform to Vietnam General Department of Taxation XML structures (`<HDon>/<DLHDon>/<DSCKS>`), 7-digit sequential invoice numbering, unique lookup codes (`TRACUU-...`), and valid RSA-SHA256 XMLDSig signatures. Duplicate invoice issuance during network retries causes tax-reporting discrepancies.
2. **Supplier XML Tampering & XSW Fraud:** Malicious or corrupted supplier XML invoices could alter `<DGia>` (unit price), `<SLuong>` (quantity), or `<MST>` (tax code), or exploit XML Signature Wrapping (XSW) by pointing `<Reference URI>` to a benign detached node instead of the full invoice document.
3. **Paying for Unreceived or Overbilled Goods (AP Leakage):** Without automated 3-Way Matching across Purchase Orders (`PO`), Goods Receipt Notes (`GRN` in `DONE` state), and Supplier Invoices (`INV`), accounts payable teams risk paying for partial/unreceived shipments (`ASSIGNED` GRNs) or accepting silent unit-price markups.
4. **Audit Trail Tampering:** Traditional mutable relational audit tables allow privileged DBAs or compromised services to execute `UPDATE` or `DELETE` statements on historical approval records without leaving cryptographic proof.

---

## 2. System Scope & Architecture

| Service / Component | Technology Stack | Port | Core Responsibility |
| :--- | :--- | :--- | :--- |
| **Service 3A (`einvoice-gateway`)** | C# / .NET 8 Web API, `SignedXml`, Redis 7, RabbitMQ 3.13 | `5001` | Tuition XMLDSig issuance with Redis idempotency; Supplier XMLDSig verification & event publishing |
| **Service 3B (`ap-reconciliation-engine`)** | Java 21 / Spring Boot 3.3.5, PostgreSQL 15, RabbitMQ AMQP | `8080` | Consumes verified invoice events, executes `BigDecimal` BR-04 3-way matching, writes SHA-256 hash-chained audit logs, calls back Odoo & Omnichannel Hub |

### End-to-End Financial Control Flow

```mermaid
flowchart LR
    ODOO["Odoo Core ERP (PO / GRN / Tuition)"]
    GW["Service 3A: einvoice-gateway (.NET 8)"]
    REDIS[("Redis 7 (Idempotency & Sequence)")]
    RMQ["RabbitMQ (erp.finance.exchange)"]
    DLQ["RabbitMQ DLQ (ap.reconciliation.invoice.dlq)"]
    AP["Service 3B: ap-reconciliation-engine (Java 21)"]
    PG[("PostgreSQL 15 (ap_reconciliation_db)")]
    HUB["Omnichannel Hub (Telegram Chief Accountant)"]

    ODOO -->|"POST /tuition/issue (X-Idempotency-Key)"| GW
    GW <-->|"idempotency:einvoice:{key}"| REDIS
    SUP["Supplier Portal / XML Upload"] -->|"POST /supplier/upload-xml"| GW
    GW -->|"XMLDSig Valid -> invoice.supplier.verified"| RMQ
    RMQ -->|"ap.reconciliation.invoice.queue"| AP
    RMQ -.->|"Rejected / Malformed Message"| DLQ
    AP -->|"GET /po-grn-summary/{po_number}"| ODOO
    AP -->|"Append-Only + SHA-256 Chain"| PG
    AP -->|"POST /reconciliation-callback"| ODOO
    AP -->|"DISCREPANCY Alert"| HUB
```

---

## 3. Stakeholders & Ownership Matrix (RACI)

| Activity | Financial Systems BA | .NET / Java Dev | QA / Security | Chief Accountant |
| :--- | :---: | :---: | :---: | :---: |
| Circular 78 XML Schema & BR-04 Rule Spec | **A / R** | C | C | **A** |
| XMLDSig Verification & XSW Guardrails | C | **R** | **A** | I |
| `BigDecimal` 3-Way Matching & Tolerance Policy | **A / R** | **R** | C | **A** |
| 3-Layer Hash-Chained Audit Design | **R** | **R** | **A** | I |
| Discrepancy Exception Handling (`PAYMENT_LOCKED`) | C | I | C | **A / R** |

---

## 4. Business & Functional Requirements

| Req ID | Type | Title | Detailed Specification |
| :--- | :--- | :--- | :--- |
| **BR-FIN-01** | Business | Circular 78 Tuition E-Invoice Issuance | Generate Circular 78 XML (`<HDon>/<DLHDon>/<DSCKS>`), sign with RSA-SHA256 XMLDSig (`SignedXml`), assign 7-digit sequential `invoice_number`, and return `TRACUU-XXXXXXXX` lookup code. |
| **FR-FIN-01** | Functional | Redis Idempotency & Replay Safety | `POST /api/v1/einvoice/tuition/issue` requires `X-Idempotency-Key` header or `idempotency_key` body field; caches serialized response in Redis (`idempotency:einvoice:{key}`, TTL 24h). First call returns `HTTP 201`; replay returns `HTTP 200` with identical payload. |
| **FR-FIN-02** | Functional | Tuition Numeric Bounds Validation | Reject `total_amount < 0`, `quantity <= 0`, `unit_price < 0`, `vat_rate < 0`, blank `order_name`, or empty `items` with `HTTP 400 ERR_INVALID_INVOICE_PAYLOAD` (resolves `BUG-007`). |
| **BR-FIN-02** | Business | Supplier XMLDSig & XSW Prevention | `POST /api/v1/einvoice/supplier/upload-xml` computes `raw_xml_hash` (`sha256:...`), enforces root/invoice-element `<Reference URI>` (`URI=""` or `#DLHDon_Id`) to block XML Signature Wrapping (`BUG-009`), extracts embedded `X509Certificate`, and verifies `SignedXml.CheckSignature(cert, true)`. Invalid/tampered XML returns `HTTP 422 ERR_INVALID_XML_SIGNATURE` and never publishes to RabbitMQ. |
| **FR-FIN-03** | Functional | Test Signing Endpoint for Non-USB-Token E2E | `POST /api/v1/einvoice/supplier/sign-sample` signs sample XML using configured `.pfx` or in-memory RSA-2048 self-signed CA (`CN=STEAM ERP E-Invoice Test CA`). |
| **FR-FIN-04** | Functional | Event-Driven RabbitMQ & DLQ Topology | Verified supplier invoices publish persistent JSON messages to Topic Exchange `erp.finance.exchange` (`invoice.supplier.verified`) -> `ap.reconciliation.invoice.queue`. Unprocessable consumer messages route (`defaultRequeueRejected=false`) via `erp.finance.dlx` (`invoice.supplier.failed`) to `ap.reconciliation.invoice.dlq`. |
| **FR-FIN-05** | Functional | Consumer `invoice_uuid` Deduplication | `ReconciliationOrchestratorService` checks `supplier_invoices.invoice_uuid` before processing; duplicate deliveries are idempotently skipped without re-invoking Odoo. |
| **BR-FIN-03** | Business | BR-04 Vendor Tax & Product Validation | Using `BigDecimal`, verify `INV.seller.tax_code == PO.vendor_tax_code` (else `VENDOR_TAX_CODE_MISMATCH`) and every `product_code` exists on `PO.po_lines` (else `PRODUCT_NOT_ON_PO`). |
| **BR-FIN-04** | Business | BR-04 Quantity Matching (`DONE` GRNs Only) | Aggregate received quantity strictly from GRNs where `state = 'DONE'` (ignoring `ASSIGNED`/`DRAFT`, resolves `BUG-011`). Accumulate split invoice lines per `product_code`; if `INV.qty > GRN.total_received_qty`, flag `QUANTITY_EXCEEDS_GRN`. |
| **BR-FIN-05** | Business | BR-04 Unit Price Tolerance (`0.5%`) | Evaluate `\|INV.unit_price - PO.unit_price\| / PO.unit_price <= 0.005` using `BigDecimal` (`RoundingMode.HALF_UP`, scale 10). Deviations above `0.5%` flag `PRICE_EXCEEDS_TOLERANCE`. |
| **FR-FIN-06** | Functional | Odoo AP Callback & Hub Alerting | `MATCHED` -> callback `READY_TO_PAY` to Odoo. `DISCREPANCY` -> callback `PAYMENT_LOCKED` to Odoo (including `audit_hash`) + non-fatal alert to Omnichannel Hub (`POST /api/v1/hub/notifications/asset-maintenance`). |
| **BR-FIN-06** | Business | 3-Layer Immutable Audit Trail & Hash-Chaining | Record `THREE_WAY_MATCHING` evaluations in `immutable_audit_logs` chained via `previous_hash -> current_hash` from `GENESIS_0000...0000`. Enforce immutability at Repository, JPA (`@Immutable`, `@PreUpdate`, `@PreRemove`), and PostgreSQL trigger (`trg_immutable_audit_logs_append_only`) layers. |
| **FR-FIN-07** | Functional | Canonical JSONB Hashing & Chain Verification | Normalize JSONB numbers (`BigDecimal.stripTrailingZeros().toPlainString()`) and sort map keys (`TreeMap`) so PostgreSQL JSONB round-trips preserve hash determinism (`BUG-008`). Expose `GET /api/v1/ap/audit-logs/verify-chain`. |

---

## 5. Non-Functional Requirements

| NFR ID | Category | Requirement | Implementation Evidence |
| :--- | :--- | :--- | :--- |
| **NFR-FIN-01** | Security | Internal API Key Authentication | `InternalApiKeyMiddleware` enforces `X-Internal-Api-Key` on `/api/v1/*` using `CryptographicOperations.FixedTimeEquals` (`HTTP 401 ERR_UNAUTHORIZED`). |
| **NFR-FIN-02** | Security | Dependency CVE Hygiene | `System.Security.Cryptography.Xml` upgraded from `8.0.2` to `8.0.5` (`BUG-010`), eliminating all 12 `NU1903` advisories with clean `.NET 8` build. |
| **NFR-FIN-03** | Security | Zero Hardcoded Secrets | All credentials read from environment variables (`.env` / `.env.example`); `.env` excluded via `.gitignore`. |
| **NFR-FIN-04** | API Contract | `snake_case` & Envelope Standard | All REST responses use `ApiEnvelope` (`success`, `code`, `message`, `data`/`errors`, `timestamp`) and `snake_case` JSON keys per `AGENTS.md`. |
| **NFR-FIN-05** | Precision | Financial Arithmetic Accuracy | C# uses `decimal`; Java uses `java.math.BigDecimal` (no `float`/`double` monetary calculations). |
