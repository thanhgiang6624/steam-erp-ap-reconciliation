# Project 3: Circular 78 E-Invoice XMLDSig & Immutable 3-Way AP Audit Engine

> **CV Experience #3 — Financial Systems Business Analyst (BA × DEV × TEST)**  
> Designing, specifying, implementing, and verifying a dual-service financial compliance platform (**C# / .NET 8** + **Java 21 / Spring Boot 3**) for Vietnam Circular 78 e-invoicing, tamper-evident XMLDSig validation, automated `BigDecimal` 3-Way Accounts Payable (AP) reconciliation, and 3-layer SHA-256 hash-chained audit logging.

---

## 1. Business Problem & Compliance Drivers

Multi-branch education and hardware procurement operations face four high-impact financial and regulatory risks when processing tuition receipts and supplier VAT invoices manually:

| Risk Pillar | Business Pain Point | Engineered Financial Control |
| :--- | :--- | :--- |
| **1. Regulatory Compliance (Circular 78/2021/TT-BTC)** | Tuition invoices must follow Vietnam Circular 78 XML schemas (`<HDon>/<DLHDon>/<DSCKS>`), sequential 7-digit numbering, and RSA-SHA256 XMLDSig signatures; retry storms risk duplicate tax filings. | `einvoice-gateway` generates Circular 78 XML, signs via `SignedXml`, and enforces 24-hour Redis idempotency (`idempotency:einvoice:{key}`) returning `HTTP 201` on creation and `HTTP 200` on replay. |
| **2. Supplier XML Tampering & XSW Attacks** | Altered `<DGia>` (unit price) / `<SLuong>` (quantity) fields or XML Signature Wrapping (XSW) attacks targeting detached `<Reference URI>` nodes can inject fraudulent payables. | `XmlSigningService` computes `raw_xml_hash` (`sha256:...`), enforces root/invoice-element `<Reference URI>`, verifies `<X509Certificate>` signatures, and rejects tampering with `HTTP 422 ERR_INVALID_XML_SIGNATURE` before RabbitMQ publication. |
| **3. Paying for Unreceived or Overbilled Goods** | Paying vendor bills before warehouse Goods Receipt Notes (`GRN`) reach `DONE` state, or silently accepting unit-price markups, causes direct cash leakage. | `ap-reconciliation-engine` executes **BR-04** 3-Way Matching using `java.math.BigDecimal`, aggregating only `DONE` GRNs, validating tax code & SKUs, and enforcing a strict **`0.5%`** unit-price tolerance. |
| **4. Audit Trail Tampering** | Mutable relational audit tables allow direct `UPDATE` / `DELETE` SQL modifications on historical AP approvals without leaving cryptographic evidence. | **3-Layer Immutability** (Spring Data read/insert-only `Repository` + JPA `@Immutable`/`@PreUpdate`/`@PreRemove` + PostgreSQL trigger) combined with canonical **SHA-256 Hash-Chaining** (`GENESIS -> current_hash`). |

---

## 2. Role & Ownership (BA × DEV × TEST)

- **Business Analysis (BA):** Authored financial compliance specifications ([BRD_FINANCE_COMPLIANCE.md](./docs/BRD_FINANCE_COMPLIANCE.md)), mathematical **BR-04** matching rules ([RECONCILIATION_RULES.md](./docs/RECONCILIATION_RULES.md)), Requirement Traceability Matrix ([RTM_FINANCE.csv](./docs/RTM_FINANCE.csv)), and standardized API/discrepancy error taxonomy ([ERROR_CODE_CATALOG.csv](./docs/ERROR_CODE_CATALOG.csv)).
- **Engineering (DEV):** Built **Service 3A (`einvoice-gateway`, .NET 8)** for Circular 78 XMLDSig signing/verification, Redis idempotency, fixed-time `X-Internal-Api-Key` authentication, and RabbitMQ Dead-Letter Queue topology; built **Service 3B (`ap-reconciliation-engine`, Java 21 / Spring Boot 3)** for `BigDecimal` 3-way matching, `invoice_uuid` deduplication, Odoo/Hub callbacks, and canonical JSONB SHA-256 hash-chaining.
- **Quality Assurance & Security (TEST):** Maintained 22 traceable test cases (`TC-024`–`TC-045` in [TEST_CASES_FINANCE.csv](./docs/TEST_CASES_FINANCE.csv)) and resolved 5 tracked defects (`BUG-007`–`BUG-011` in [DEFECT_LOG_FINANCE.csv](./docs/DEFECT_LOG_FINANCE.csv)), including upgrading `System.Security.Cryptography.Xml` (`8.0.2` → `8.0.5`) to eliminate all 12 NuGet `NU1903` CVE warnings.

---

## 3. Architecture & Core Mechanisms

```mermaid
flowchart LR
    ODOO["Odoo Core ERP (PO / GRN / Tuition)"]
    GW["Service 3A: einvoice-gateway (.NET 8, :5001)"]
    REDIS[("Redis 7 (Idempotency & Sequence)")]
    RMQ["RabbitMQ (erp.finance.exchange)"]
    DLQ["Dead-Letter Queue (ap.reconciliation.invoice.dlq)"]
    AP["Service 3B: ap-reconciliation-engine (Java 21, :8080)"]
    PG[("PostgreSQL 15 (ap_reconciliation_db)")]
    HUB["Omnichannel Hub (Telegram Chief Accountant)"]

    ODOO -->|"POST /tuition/issue (X-Idempotency-Key)"| GW
    GW <-->|"idempotency:einvoice:{key}"| REDIS
    SUP["Supplier Circular 78 XML"] -->|"POST /supplier/upload-xml"| GW
    GW -->|"XMLDSig Valid -> invoice.supplier.verified"| RMQ
    RMQ -->|"ap.reconciliation.invoice.queue"| AP
    RMQ -.->|"Rejected Payload (erp.finance.dlx)"| DLQ
    AP -->|"GET /po-grn-summary/{po_number}"| ODOO
    AP -->|"3-Layer SHA-256 Hash Chain"| PG
    AP -->|"POST /reconciliation-callback"| ODOO
    AP -->|"DISCREPANCY Alert"| HUB
```

### Key Technical Highlights

1. **XMLDSig Validation & XSW Protection (`einvoice-gateway`):**
   - `POST /api/v1/einvoice/supplier/upload-xml` computes `raw_xml_hash = "sha256:..."`, loads XML with `PreserveWhitespace = true`, blocks XML Signature Wrapping (`BUG-009`) by checking `<Reference URI>` targets the root or `<DLHDon Id=...>`, extracts the embedded `X509Certificate2`, and runs `SignedXml.CheckSignature(embeddedCert, verifySignatureOnly: true)`.
   - `POST /api/v1/einvoice/supplier/sign-sample` signs sample XML using a configurable `.pfx` or an in-memory RSA-2048 CA (`CN=STEAM ERP E-Invoice Test CA`) for E2E testing without a hardware USB token.
2. **RabbitMQ Topology & Dead-Letter Queue (DLQ):**
   - Topic Exchange `erp.finance.exchange` routes `invoice.supplier.verified` to durable queue `ap.reconciliation.invoice.queue`.
   - `RabbitMqConfig` sets `defaultRequeueRejected = false`, routing poisoned or unprocessable messages to Direct Exchange `erp.finance.dlx` (`invoice.supplier.failed`) → `ap.reconciliation.invoice.dlq`.
   - Consumer-side `ReconciliationOrchestratorService` also deduplicates by `invoice_uuid` in `supplier_invoices`.
3. **BR-04 3-Way Matching with `BigDecimal` & `0.5%` Tolerance (`ThreeWayMatchingService`):**
   - **Tax Code & SKU Checks:** Validates `INV.seller.tax_code == PO.vendor_tax_code` (`VENDOR_TAX_CODE_MISMATCH`) and verifies every invoiced `product_code` exists on the PO (`PRODUCT_NOT_ON_PO`).
   - **Quantity Rule (`DONE` GRNs Only):** Sums received quantities strictly across GRNs with `state = 'DONE'` (ignoring `ASSIGNED`/`DRAFT`, `BUG-011`) and accumulates split invoice lines per SKU (`QUANTITY_EXCEEDS_GRN`).
   - **Unit Price Tolerance:** Computes `|INV.unit_price - PO.unit_price| / PO.unit_price <= 0.005` (`0.5%`) in `BigDecimal` (`RoundingMode.HALF_UP`, scale 10) (`PRICE_EXCEEDS_TOLERANCE`).
   - **Decision:** Clean match → `MATCHED` / `READY_TO_PAY`; any discrepancy → `DISCREPANCY` / `PAYMENT_LOCKED` + non-fatal alert to Chief Accountant.
4. **3-Layer SHA-256 Hash-Chaining Immutability (`ImmutableAuditLogService`):**
   - **Layer 1 (Repository):** `ImmutableAuditLogRepository` extends `Repository<ImmutableAuditLog, Long>` exposing only read and `save` operations.
   - **Layer 2 (JPA Entity):** `@Immutable` plus `@PreUpdate` and `@PreRemove` hooks throwing `UnsupportedOperationException`.
   - **Layer 3 (PostgreSQL Trigger):** [data.sql](./ap-reconciliation-engine/src/main/resources/data.sql) installs `trg_immutable_audit_logs_append_only` (`BEFORE UPDATE OR DELETE`) raising a SQL exception on direct database mutation attempts.
   - **Canonical JSONB Verification:** `normalizeForCanonicalJson` sorts map keys (`TreeMap`) and normalizes numbers via `BigDecimal.stripTrailingZeros().toPlainString()` (`BUG-008`), allowing `GET /api/v1/ap/audit-logs/verify-chain` to verify every link from `GENESIS_0000...0000`.

---

## 4. Ecosystem Integration Context

In the multi-project **STEAM ERP Ecosystem**, Project 3 operates as the financial compliance and audit plane alongside two sibling repositories:

- **Upstream / Callback (`odoo-core`):**
  - Calls `POST /api/v1/einvoice/tuition/issue` with `X-Internal-Api-Key` and `X-Idempotency-Key` when tuition orders are confirmed.
  - Exposes `GET /api/v1/erp/procurement/po-grn-summary/{po_number}` for `ap-reconciliation-engine` to fetch PO lines and `DONE` GRNs, and receives `POST /api/v1/erp/procurement/reconciliation-callback` (`READY_TO_PAY` or `PAYMENT_LOCKED` + `audit_hash`).
- **Downstream Alerting (`omnichannel-hub`):**
  - Receives `POST /api/v1/hub/notifications/asset-maintenance` (`maintenance_type: AP_RECONCILIATION_DISCREPANCY`) whenever BR-04 flags a discrepancy, dispatching a Telegram alert to the Chief Accountant.

When running Project 3 standalone, configure `ODOO_BASE_URL` and `OMNICHANNEL_HUB_URL` in `.env` (defaulting to `http://host.docker.internal:8069` and `http://host.docker.internal:3000`).

---

## 5. Standalone Quick Start

This repository includes a self-contained [docker-compose.yml](./docker-compose.yml) (PostgreSQL 15 `ap_reconciliation_db`, Redis 7, RabbitMQ 3.13 Management, `einvoice-gateway`, and `ap-reconciliation-engine`) plus [init-db.sql](./init-db.sql) and [.env.example](./.env.example).

### Prerequisites
- Docker & Docker Compose v2 (for full-stack container startup)
- Optional local SDKs: `.NET 8 SDK` (`dotnet`) and `JDK 21` + `Maven` (`mvn`)

### Start the Standalone Stack

```bash
# 1. Create local environment file from template and set secrets
cp .env.example .env

# 2. Build and start PostgreSQL 15, Redis 7, RabbitMQ 3.13, Service 3A, and Service 3B
docker compose up --build -d

# 3. Verify service health
curl http://localhost:5001/health
curl http://localhost:8080/health

# 4. Verify immutable audit chain integrity
curl http://localhost:8080/api/v1/ap/audit-logs/verify-chain
```

> **RabbitMQ Management UI:** `http://localhost:15672` (credentials from `RABBITMQ_USER` / `RABBITMQ_PASSWORD` in `.env`).  
> **Swagger UI (Development):** `http://localhost:5001/swagger` when `ASPNETCORE_ENVIRONMENT=Development`.

---

## 6. REST API Endpoints

### Service 3A — `einvoice-gateway` (`:5001`)

| Method | Path | Required Headers | Description |
| :--- | :--- | :--- | :--- |
| `GET` | `/health` | — | Service liveness check (`ApiEnvelope`) |
| `POST` | `/api/v1/einvoice/tuition/issue` | `X-Internal-Api-Key`, `X-Idempotency-Key` | Sign Circular 78 tuition XML (`201` created / `200` Redis replay) |
| `POST` | `/api/v1/einvoice/supplier/upload-xml` | `X-Internal-Api-Key` | Verify supplier XMLDSig & publish `invoice.supplier.verified` (`202` / `422`) |
| `POST` | `/api/v1/einvoice/supplier/sign-sample` | `X-Internal-Api-Key` | Sign sample XML with test RSA-2048 CA for E2E testing |

### Service 3B — `ap-reconciliation-engine` (`:8080`)

| Method | Path | Description |
| :--- | :--- | :--- |
| `GET` | `/health` | Service liveness check (`ApiEnvelope`) |
| `GET` | `/api/v1/ap/reconciliations` | List all 3-way AP reconciliation results |
| `GET` | `/api/v1/ap/reconciliations/{poNumber}` | Query reconciliation history by PO number |
| `GET` | `/api/v1/ap/audit-logs` | List ordered append-only audit records |
| `GET` | `/api/v1/ap/audit-logs/verify-chain` | Recompute & verify SHA-256 hash chain across all `immutable_audit_logs` |

---

## 7. Automated Tests & Security Verification

### Service 3A — `.NET 8` Unit & Controller Validation Tests (Verified Locally)

```bash
dotnet build einvoice-gateway/src/EInvoiceGateway.csproj
dotnet run --project einvoice-gateway/tests/EInvoiceGateway.Tests/EInvoiceGateway.Tests.csproj
```

- **Build Status:** `0 Warning(s), 0 Error(s)` — all 12 `NU1903` advisories resolved after upgrading `System.Security.Cryptography.Xml` to `8.0.5` (`BUG-010`).
- **Test Result:** **8/8 passed** (`TC-024`–`TC-031`): XMLDSig sign & verify round-trip, tampered `<DGia>` rejection, unsigned XML rejection, XSW non-root `<Reference URI>` & malformed XML rejection, Circular 78 tuition XML signing to disk, Redis idempotent `200` replay, negative/zero numeric validation (`BUG-007`), and `InternalApiKeyMiddleware` `401` enforcement.

### Service 3B — `Java 21 / JUnit 5` Test Suite

```bash
cd ap-reconciliation-engine
mvn test
```

- **Implemented Test Methods (9 tests across 3 test classes):**
  - [ThreeWayMatchingServiceTest.java](./ap-reconciliation-engine/src/test/java/com/steamerp/apreconciliation/service/ThreeWayMatchingServiceTest.java) (`TC-032`–`TC-037`): Exact match, `±0.5%` boundary, `±0.51%` discrepancy, `DONE` vs `ASSIGNED` GRN aggregation, partial GRN, vendor tax mismatch, and unknown SKU.
  - [ReconciliationOrchestratorServiceTest.java](./ap-reconciliation-engine/src/test/java/com/steamerp/apreconciliation/service/ReconciliationOrchestratorServiceTest.java) (`TC-038`): `invoice_uuid` deduplication + `PAYMENT_LOCKED` callback & Hub alert.
  - [ImmutableAuditLogServiceTest.java](./ap-reconciliation-engine/src/test/java/com/steamerp/apreconciliation/service/ImmutableAuditLogServiceTest.java) (`TC-040`, `TC-041`, `TC-043`): Genesis hash-chaining, tampered `snapshot_after` detection, and JSONB numeric canonicalization.

---

## 8. Repository Structure & BA/QA Documentation

| Artifact | Purpose |
| :--- | :--- |
| [BRD_FINANCE_COMPLIANCE.md](./docs/BRD_FINANCE_COMPLIANCE.md) | Business Requirements Document (Circular 78, BR-04, RACI, NFRs) |
| [USER_STORIES_AND_AC.md](./docs/USER_STORIES_AND_AC.md) | 8 INVEST User Stories, Gherkin AC & `BR-04` Boundary Value Analysis table |
| [API_CONTRACT_FINANCE.md](./docs/API_CONTRACT_FINANCE.md) | Standalone REST API (`3A`/`3B`), Circular 78 XML, RabbitMQ DLQ & curl/PowerShell commands |
| [RECONCILIATION_RULES.md](./docs/RECONCILIATION_RULES.md) | Cryptographic XMLDSig, BR-04 formulas, & SHA-256 hash-chaining spec |
| [UAT_SIGNOFF_AND_INTERVIEW_DEFENSE.md](./docs/UAT_SIGNOFF_AND_INTERVIEW_DEFENSE.md) | UAT sign-off, CVE & compliance matrix, and 10 FinTech BA STAR interview answers |
| [RTM_FINANCE.csv](./docs/RTM_FINANCE.csv) | Requirement Traceability Matrix mapping BR/FR/NFRs to code & tests |
| [TEST_CASES_FINANCE.csv](./docs/TEST_CASES_FINANCE.csv) | Detailed QA & automated test catalog (`TC-024`–`TC-045`) |
| [DEFECT_LOG_FINANCE.csv](./docs/DEFECT_LOG_FINANCE.csv) | Defect & security CVE log (`BUG-007`–`BUG-011`) |
| [ERROR_CODE_CATALOG.csv](./docs/ERROR_CODE_CATALOG.csv) | REST Envelope codes & BR-04 discrepancy reason catalog |
| [ci.yml](./.github/workflows/ci.yml) | GitHub Actions CI workflow (`.NET 8` build/tests & `Java 21` Maven JUnit 5 suite) |
| [docker-compose.yml](./docker-compose.yml) | Standalone multi-container stack definition |
| [.env.example](./.env.example) | Environment configuration template (no hardcoded secrets) |
| [init-db.sql](./init-db.sql) | PostgreSQL standalone database extension initializer |
| [sample-supplier-invoice.xml](./einvoice-gateway/samples/sample-supplier-invoice.xml) | Signed Circular 78 supplier VAT invoice XML sample |
| [EInvoiceGateway.csproj](./einvoice-gateway/src/EInvoiceGateway.csproj) | Service 3A `.NET 8` project manifest |
| [pom.xml](./ap-reconciliation-engine/pom.xml) | Service 3B `Java 21 / Spring Boot 3.3.5` Maven manifest |
