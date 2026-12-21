# 01 — Business Requirements Document (BRD) & Process Flow

> **Role Perspective:** `[BA hay viết]` — Compliance & Financial Systems Business Analyst  
> **Document ID:** `BRD-FIN-2026-03`  
> **Project:** `project-3-ap-reconciliation` (`einvoice-gateway` + `ap-reconciliation-engine`)  
> **Related Docs:** [02_USER_STORIES_AND_AC.md](./02_USER_STORIES_AND_AC.md) | [03_API_DATA_AND_ERROR_SPEC.md](./03_API_DATA_AND_ERROR_SPEC.md) | [04_RTM.csv](./04_RTM.csv) | [05_TEST_CASES.csv](./05_TEST_CASES.csv) | [06_UAT_AND_DEFECT_LOG.md](./06_UAT_AND_DEFECT_LOG.md)

> **Standalone Hygiene Note:** Code artifacts outside `./docs/` are cited as inline paths relative to the `project-3-ap-reconciliation/` repository root (no parent-relative links).

---

## 1. Executive Summary & Business Problem

In a multi-branch STEAM Education & EdTech enterprise, high-frequency tuition billing and STEM hardware procurement (robotics kits, lab equipment) flow continuously across ERP, payment channels, warehouses, suppliers, and tax authorities. Handling these documents manually or without cryptographic controls creates four critical financial and regulatory risks:

1. **Regulatory Non-Compliance (Circular 78/2021/TT-BTC & Decree 123/2020/ND-CP):** Tuition and B2B VAT invoices must conform to Vietnam General Department of Taxation XML structures (`<HDon>/<DLHDon>/<DSCKS>`), 7-digit sequential numbering (`SHDon`), unique lookup codes (`TRACUU-XXXXXXXX`), and RSA-SHA256 XMLDSig signatures. Network retries without idempotency cause duplicate tax filings.
2. **Supplier XML Tampering & XSW Fraud:** Malicious or corrupted supplier VAT invoices may alter `<DGia>` (unit price), `<SLuong>` (quantity), or `<MST>` (tax code), or exploit **XML Signature Wrapping (XSW)** by pointing `<Reference URI>` to a benign wrapped node instead of the full invoice document.
3. **Paying for Unreceived or Overbilled Goods (AP Cash Leakage):** Without automated **`BR-04` 3-Way Matching** across Purchase Orders (`PO`), Goods Receipt Notes (`GRN` strictly in `DONE` state), and Supplier Invoices (`INV`), accounts payable teams risk paying for unreceived stock (`ASSIGNED`/`DRAFT` GRNs) or unapproved price markups.
4. **Mutable Audit Trail Tampering:** Standard relational audit tables allow privileged DBAs or compromised services to run `UPDATE` or `DELETE` against historical approval records without leaving cryptographic proof.

---

## 2. Compliance Drivers

| Mandate / Standard | Requirement Focus | Project 3 Control Implementation |
| :--- | :--- | :--- |
| **Circular 78/2021/TT-BTC** | Standard XML hierarchy (`<HDon>/<DLHDon>/<DSCKS>`, `PBan=2.0.1`), 7-digit `SHDon`, lookup code | `XmlSigningService.BuildTuitionCircular78Xml` (`1C26TAA`, `D7`, `TRACUU-*`) |
| **Decree 123/2020/ND-CP** | Electronic signature integrity & prevention of duplicate tax invoice issuance | RSA-SHA256 `SignedXml` + Redis `idempotency:einvoice:{key}` (24h TTL, `201`/`200` replay) |
| **W3C XMLDSig & Anti-XSW** | Signature must bind root document; reject tampered `<DGia>`, unsigned, or wrapped XML | `HasWholeDocumentReference` (`URI=""` or `#HDon...`) + `HTTP 422 ERR_INVALID_XML_SIGNATURE` |
| **Internal AP Policy (`BR-04`)** | Exact monetary arithmetic, vendor MST/SKU check, `DONE`-only GRN sum, `±0.5%` price tolerance | `ThreeWayMatchingService.java` using `java.math.BigDecimal` (`HALF_UP`, scale `10`) |
| **SOX-Style Immutable Audit** | Prevent & cryptographically detect retroactive ledger `UPDATE`/`DELETE` | 3-Layer lock (Repository + JPA `@Immutable`/`@PreUpdate`/`@PreRemove` + PostgreSQL trigger) + canonical SHA-256 hash chain |

---

## 3. Business Objectives & KPIs

| Objective ID | Business Objective | Target KPI / Metric | Baseline Control |
| :--- | :--- | :--- | :--- |
| **BO-FIN-01** | Zero duplicate tuition e-invoices during HTTP retry storms | **0** duplicate `SHDon` tax numbers issued per idempotency key | Redis 24h cache (`FR-FIN-01`) |
| **BO-FIN-02** | Block fraudulent/tampered supplier XML before entering AP queue | **100%** unsigned, tampered `<DGia>`, and XSW payloads rejected (`HTTP 422`) | XMLDSig + XSW guard (`BR-FIN-02`) |
| **BO-FIN-03** | Prevent AP cash leakage from unreceived goods or price creep | **0** invoices auto-approved when `INV.qty > DONE GRN` or variance `> 0.5%` | `BR-04` `BigDecimal` engine (`BR-FIN-03..05`) |
| **BO-FIN-04** | Guarantee tamper-evident financial auditability for external audits | **100%** reconciliation records chained from `GENESIS` & verifiable via API | 3-Layer SHA-256 audit (`BR-FIN-06`, `FR-FIN-07`) |
| **BO-FIN-05** | Keep AP processing resilient against poison messages & outage noise | **0** infinite RabbitMQ requeue loops; non-fatal alerting preserves DB commit | DLQ `erp.finance.dlx` + non-fatal Hub client |

---

## 4. Project Scope

### 4.1. In Scope
- **Service 3A — `einvoice-gateway` (`.NET 8`, Port `:5001`):**
  - Circular 78 tuition XML generation, RSA-SHA256 XMLDSig signing, disk persistence (`/invoices/out/{yyyy}/{MM}/{invoice_number}_signed.xml`), Redis idempotency (`201`/`200`), and numeric bounds validation.
  - Supplier XMLDSig validation (`PreserveWhitespace = true`), `raw_xml_hash` (`sha256:...`), anti-XSW root reference guard, test CA signing endpoint (`/sign-sample`), and persistent RabbitMQ event publishing.
  - Constant-time `X-Internal-Api-Key` middleware (`CryptographicOperations.FixedTimeEquals`).
- **Service 3B — `ap-reconciliation-engine` (`Java 21 / Spring Boot 3.3.5`, Port `:8080`):**
  - RabbitMQ consumer (`ap.reconciliation.invoice.queue`), Dead-Letter Queue (`erp.finance.dlx` → `ap.reconciliation.invoice.dlq`), and `invoice_uuid` deduplication.
  - `BigDecimal` `BR-04` 3-Way Matching engine (vendor MST, PO SKU existence, `DONE`-only GRN sum, split invoice accumulation, `±0.5%` unit price tolerance).
  - 3-Layer append-only `immutable_audit_logs` with canonical JSONB SHA-256 hash-chaining and `verify-chain` REST endpoint.
  - Odoo PO/GRN fetch & `READY_TO_PAY`/`PAYMENT_LOCKED` callback, plus non-fatal Omnichannel Hub discrepancy alert.
- **Interactive Zero-Dependency Standalone Demo (`demo/run_demo.py`, Port `:5080`):**
  - Pure Python 3 stdlib simulation of Service 3A, DLQ, `BR-04`, and SHA-256 tamper detection with automated `unittest` suite.

### 4.2. Out of Scope
- Live hardware USB Token HSM integration with Vietnam General Department of Taxation (GDT) portal (simulated via configurable `.pfx` or in-memory RSA-2048 CA `CN=STEAM ERP E-Invoice Test CA`).
- Direct bank payment execution / wire transfer disbursement (scope ends at authorizing `READY_TO_PAY` or locking `PAYMENT_LOCKED` in Odoo ERP).
- Implementing Odoo Core ERP or Omnichannel Hub internals (consumed via documented REST contracts).
- Invoice cancellation / credit-note adjustment workflows (future Phase 2 backlog).

---

## 5. System Architecture & RACI Matrix

| Component | Tech Stack | Port | Primary Responsibility |
| :--- | :--- | :--- | :--- |
| **Service 3A (`einvoice-gateway`)** | C# / .NET 8 Web API, `SignedXml`, Redis 7, RabbitMQ 3.13 | `5001` | Tuition XMLDSig issuance with Redis idempotency; supplier XMLDSig & XSW verification; event publishing |
| **Service 3B (`ap-reconciliation-engine`)** | Java 21 / Spring Boot 3.3.5, PostgreSQL 15, RabbitMQ AMQP | `8080` | Consumes verified events, executes `BigDecimal` `BR-04` matching, writes SHA-256 audit chain, sends Odoo/Hub callbacks |
| **Standalone Live Demo (`demo/`)** | Python 3 stdlib (`http.server`, `Decimal`, `hmac`, `xml.etree`) | `5080` | Zero-Docker interactive walkthrough of all 4 compliance pillars |

### RACI Ownership Matrix

| Activity | Financial Systems BA | .NET / Java Dev | QA / Security | Chief Accountant |
| :--- | :---: | :---: | :---: | :---: |
| Circular 78 XML Schema & `BR-04` Policy Spec | **A / R** | C | C | **A** |
| XMLDSig Verification & Anti-XSW Guardrails | C | **R** | **A** | I |
| `BigDecimal` 3-Way Matching & `±0.5%` Tolerance | **A / R** | **R** | C | **A** |
| 3-Layer SHA-256 Immutable Audit Design | **R** | **R** | **A** | I |
| Exception Handling (`PAYMENT_LOCKED` Review) | C | I | C | **A / R** |

*(R = Responsible, A = Accountable, C = Consulted, I = Informed)*

---

## 6. End-to-End Process Flow (Binary Decision Nodes)

```mermaid
flowchart TD
    START["Supplier Uploads Circular 78 XML or Odoo Issues Tuition"] --> TYPE{"Is Tuition E-Invoice?"}

    TYPE -->|"Yes"| AUTH_T{"Valid API Key and Bounds?"}
    AUTH_T -->|"No"| REJ_T["Return HTTP 401 or 400 Envelope"]
    AUTH_T -->|"Yes"| IDEM{"Idempotency Key Cached?"}
    IDEM -->|"Yes"| REPLAY["Return HTTP 200 Cached Invoice"]
    IDEM -->|"No"| SIGN_T["Sign TT78 XML and Cache 24h (HTTP 201)"]

    TYPE -->|"No (Supplier XML)"| VERIFY{"XMLDSig Valid and Root URI?"}
    VERIFY -->|"No"| REJ_XML["Return HTTP 422 and Log to DLQ"]
    VERIFY -->|"Yes"| PUB["Publish invoice.supplier.verified (HTTP 202)"]
    PUB --> MQ["Queue: ap.reconciliation.invoice.queue"]
    MQ --> PARSE{"Valid JSON and New UUID?"}
    PARSE -->|"No"| DLQ["Route to ap.reconciliation.invoice.dlq"]
    PARSE -->|"Yes"| FETCH["Fetch PO and DONE GRNs from Odoo"]
    FETCH --> MATCH{"BR-04 Checks All Pass?"}
    MATCH -->|"Yes"| AUDIT_OK["Write SHA-256 Audit: MATCHED"]
    AUDIT_OK --> PAY["Callback Odoo: READY_TO_PAY"]
    MATCH -->|"No"| AUDIT_FAIL["Write SHA-256 Audit: DISCREPANCY"]
    AUDIT_FAIL --> LOCK["Callback Odoo: PAYMENT_LOCKED and Alert Hub"]
```

---

## 7. Business & Functional Requirements Summary

| Req ID | Type | Title | Core Specification |
| :--- | :--- | :--- | :--- |
| **BR-FIN-01** | Business | Circular 78 Tuition E-Invoice Issuance | Generate `<HDon>/<DLHDon>/<DSCKS>`, RSA-SHA256 XMLDSig, 7-digit `SHDon`, and `TRACUU-XXXXXXXX` lookup code. |
| **FR-FIN-01** | Functional | Redis Idempotency & Replay Safety | Cache response at `idempotency:einvoice:{key}` (24h TTL). First call `HTTP 201`; replay `HTTP 200` with identical payload. |
| **FR-FIN-02** | Functional | Tuition Numeric Bounds Validation | Reject `total_amount < 0`, `quantity <= 0`, `unit_price < 0`, `vat_rate < 0`, blank `order_name`, or empty `items` (`HTTP 400`, `BUG-007`). |
| **BR-FIN-02** | Business | Supplier XMLDSig & XSW Prevention | Compute `raw_xml_hash`, enforce root/invoice `<Reference URI>`, verify embedded X.509 signature; invalid → `HTTP 422` (`BUG-009`). |
| **FR-FIN-03** | Functional | Sample XML Test Signing Endpoint | `POST /api/v1/einvoice/supplier/sign-sample` signs XML with `.pfx` or in-memory RSA-2048 CA (`CN=STEAM ERP E-Invoice Test CA`). |
| **FR-FIN-04** | Functional | RabbitMQ Topic & DLQ Topology | `erp.finance.exchange` (`invoice.supplier.verified`) → queue → `defaultRequeueRejected=false` → `erp.finance.dlx` → DLQ. |
| **FR-FIN-05** | Functional | Consumer `invoice_uuid` Deduplication | Skip duplicate deliveries if `supplier_invoices.invoice_uuid` already exists without invoking Odoo. |
| **BR-FIN-03** | Business | `BR-04` Vendor Tax & PO SKU Check | Verify `INV.seller.tax_code == PO.vendor_tax_code` (`VENDOR_TAX_CODE_MISMATCH`) and SKU on PO (`PRODUCT_NOT_ON_PO`). |
| **BR-FIN-04** | Business | `BR-04` `DONE`-Only GRN Quantity Match | Sum received qty strictly from `state='DONE'` GRNs (ignore `ASSIGNED`/`DRAFT`, `BUG-011`) and accumulate split invoice lines (`QUANTITY_EXCEEDS_GRN`). |
| **BR-FIN-05** | Business | `BR-04` `±0.5%` Price Tolerance | Check `\|INV.price - PO.price\| / PO.price <= 0.005` via `BigDecimal` (`HALF_UP`, scale `10`), else `PRICE_EXCEEDS_TOLERANCE`. |
| **FR-FIN-06** | Functional | Odoo Callback & Non-Fatal Hub Alert | Send `READY_TO_PAY` or `PAYMENT_LOCKED` (+ `audit_hash`) to Odoo; on `DISCREPANCY` alert Omnichannel Hub non-fatally. |
| **BR-FIN-06** | Business | 3-Layer Immutable SHA-256 Audit Chain | Repository + JPA `@Immutable`/`@PreUpdate`/`@PreRemove` + PostgreSQL trigger + hash chain from `GENESIS_0000...`. |
| **FR-FIN-07** | Functional | Canonical JSONB Hashing & Verification | Normalize JSONB numbers (`stripTrailingZeros().toPlainString()`) and sort keys (`TreeMap`, `BUG-008`); expose `GET /verify-chain`. |

---

## 8. Non-Functional Requirements (NFRs)

| NFR ID | Category | Requirement | Implementation Evidence |
| :--- | :--- | :--- | :--- |
| **NFR-FIN-01** | Security | Constant-Time Internal API Key Auth | `InternalApiKeyMiddleware.cs` uses `CryptographicOperations.FixedTimeEquals` (`HTTP 401 ERR_UNAUTHORIZED`). |
| **NFR-FIN-02** | Security | Dependency CVE Hygiene | `System.Security.Cryptography.Xml` upgraded `8.0.2` → `8.0.5` (`BUG-010`), eliminating all 12 `NU1903` advisories. |
| **NFR-FIN-03** | Security | Zero Hardcoded Secrets | All credentials loaded from `.env` / environment variables (`.env.example` template; `.env` gitignored). |
| **NFR-FIN-04** | API Contract | `snake_case` & Unified Envelope | Both services emit `ApiEnvelope` (`success`, `code`, `message`, `data`/`errors`, `timestamp`) with `snake_case` keys. |
| **NFR-FIN-05** | Precision | Exact Financial Arithmetic | C# uses `decimal`; Java uses `java.math.BigDecimal`; Python demo uses `decimal.Decimal` (`ROUND_HALF_UP`). |
| **NFR-FIN-06** | Resilience | Non-Fatal Notification Isolation | `OmnichannelNotificationClient.java` swallows Hub outage errors so `PAYMENT_LOCKED` ledger commits survive. |
