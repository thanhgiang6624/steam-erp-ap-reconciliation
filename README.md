# Project 3: Circular 78 E-Invoice XMLDSig & Immutable 3-Way AP Audit Engine

> **CV Experience #3 — Financial Systems Business Analyst (BA × DEV × TEST)**  
> Designing, specifying, implementing, and verifying a dual-service financial compliance platform (**C# / .NET 8** + **Java 21 / Spring Boot 3**) for Vietnam Circular 78 e-invoicing, tamper-evident XMLDSig validation, automated `BigDecimal` 3-Way Accounts Payable (AP) reconciliation, and 3-layer SHA-256 hash-chained audit logging.

---

## 1. Run Standalone Live Demo (Zero Docker, Zero Setup)

Explore all 4 financial compliance workflows live in your browser using **only Python 3 standard library** (no Docker, PostgreSQL, RabbitMQ, or Java required):

```bash
python demo/run_demo.py
# Open http://localhost:5080
```

Interactive 4-tab web UI ([demo/index.html](./demo/index.html), backed by [demo/run_demo.py](./demo/run_demo.py)):
1. **Tuition E-Invoice TT78 & Idempotency:** Issue signed Circular 78 XML (`201`), replay same key (`200` cached), reject negative amount (`400`, `BUG-007`), enforce `X-Internal-Api-Key` (`401`).
2. **Supplier XMLDSig, XSW Attack & DLQ Inspector:** Sign valid XML (`202` → auto-reconcile), tamper `<DGia>`, inject XSW `URI="#WrappedFakeNode"` (`BUG-009`), or strip `<Signature>` → `HTTP 422` + `ap.reconciliation.invoice.dlq` inspector.
3. **3-Way AP Matching `BR-04` (`Decimal` BVA):** One-click presets (`Exact 100%`, `+0.50% PASS`, `+0.51% FAIL`, `Partial GRN 8 vs 10` ignoring `ASSIGNED` GRN `BUG-011`, `Wrong Tax Code`).
4. **SHA-256 Hash-Chain Audit & Tamper Simulator:** Inspect `GENESIS → current_hash` links, click **Simulate DB Tamper** → instant red alert at `broken_at_id`, then **Reset Demo**.

---

## 2. Business Problem & Compliance Drivers

| Risk Pillar | Business Pain Point | Engineered Financial Control |
| :--- | :--- | :--- |
| **1. Circular 78/2021/TT-BTC** | Tuition invoices require `<HDon>/<DLHDon>/<DSCKS>`, 7-digit `SHDon`, and RSA-SHA256 XMLDSig; retries risk duplicate tax filings. | `einvoice-gateway` generates Circular 78 XML, signs via `SignedXml`, and enforces 24h Redis idempotency (`201` created / `200` replay). |
| **2. Supplier XML Tampering & XSW** | Altered `<DGia>`/`<SLuong>`/`<MST>` or detached `<Reference URI>` XSW attacks inject fraudulent payables. | `XmlSigningService` computes `raw_xml_hash`, enforces root/invoice `<Reference URI>` (`BUG-009`), verifies X.509 cert, and rejects invalid XML with `HTTP 422`. |
| **3. AP Leakage (Unreceived / Overbilled)** | Paying vendor bills before GRNs reach `DONE` state or accepting unit-price markups leaks cash. | `ap-reconciliation-engine` runs **BR-04** 3-Way Matching in `java.math.BigDecimal`, summing only `DONE` GRNs (`BUG-011`) with strict `±0.5%` price tolerance. |
| **4. Audit Trail Tampering** | Mutable audit tables allow direct SQL `UPDATE`/`DELETE` on historical AP approvals without proof. | **3-Layer Immutability** (Repository + JPA `@Immutable`/`@PreUpdate`/`@PreRemove` + PostgreSQL trigger) + canonical **SHA-256 Hash-Chaining** (`BUG-008`). |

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

- **Service 3A (`einvoice-gateway`, `.NET 8`, `:5001`):** `XmlSigningService`, `CertificateProvider` (in-memory RSA-2048 CA or `.pfx`), `RedisIdempotencyService`, `InternalApiKeyMiddleware` (`FixedTimeEquals`), `RabbitMqPublisherService`.
- **Service 3B (`ap-reconciliation-engine`, `Java 21 / Spring Boot 3.3.5`, `:8080`):** `RabbitMqConfig` (`defaultRequeueRejected=false`, `erp.finance.dlx`), `ReconciliationOrchestratorService` (`invoice_uuid` dedup), `ThreeWayMatchingService` (`BigDecimal` `BR-04`), `ImmutableAuditLogService` (canonical JSONB SHA-256 chain), `OmnichannelNotificationClient` (non-fatal Hub alert).
- **PostgreSQL Append-Only Trigger:** [data.sql](./ap-reconciliation-engine/src/main/resources/data.sql) installs `trg_immutable_audit_logs_append_only` (`BEFORE UPDATE OR DELETE`).

---

## 4. Full Docker Compose Quick Start

```bash
cp .env.example .env
docker compose up --build -d

curl http://localhost:5001/health
curl http://localhost:8080/health
curl http://localhost:8080/api/v1/ap/audit-logs/verify-chain
```

> **RabbitMQ Management UI:** `http://localhost:15672` (credentials in `.env`).  
> **Swagger UI (Dev):** `http://localhost:5001/swagger`.

---

## 5. Automated Test Suites (3 Parallel CI Jobs)

All 3 suites run automatically in [ci.yml](./.github/workflows/ci.yml):

| Suite | Command | Coverage Scope |
| :--- | :--- | :--- |
| **Service 3A (`.NET 8`)** | `dotnet run --project einvoice-gateway/tests/EInvoiceGateway.Tests/EInvoiceGateway.Tests.csproj` | **8/8 tests** (`TC-024`–`TC-031`, `TC-045`): TT78 signing, Redis `201`/`200` replay, `BUG-007` bounds, `401` auth, XMLDSig/XSW `BUG-009`, `NU1903` CVE fix `8.0.5` (`BUG-010`) |
| **Service 3B (`Java 21 / JUnit 5`)** | `cd ap-reconciliation-engine && mvn -B test` | **9 `@Test` methods** (`TC-032`–`TC-038`, `TC-040`, `TC-041`, `TC-043`): `±0.5%` BVA, `DONE`-only GRN (`BUG-011`), tax/SKU mismatch, dedup, SHA-256 chain & JSONB canonicalization (`BUG-008`) |
| **Standalone Demo (`Python 3`)** | `python -m unittest discover -s demo -v` | Ephemeral-port E2E suite ([demo/test_demo.py](./demo/test_demo.py)): `/health`, `401`, `201`/`200` replay, `400` bounds, XML sign/verify `202`, tamper/XSW/unsigned `422` + DLQ, `BR-04` BVA, SHA-256 tamper & reset |

---

## 6. Clean 6-File BA / DEV / TEST Documentation Index

| # | Document | Role Perspective | Purpose |
| :-: | :--- | :--- | :--- |
| 1 | [01_BRD_AND_PROCESS_FLOW.md](./docs/01_BRD_AND_PROCESS_FLOW.md) | `[BA hay viết]` | Compliance drivers (TT78, Decree 123, XMLDSig, `BR-04`, SHA-256), KPIs, Scope, RACI, E2E Mermaid flow, NFRs |
| 2 | [02_USER_STORIES_AND_AC.md](./docs/02_USER_STORIES_AND_AC.md) | `[BA hay viết]` | 8 INVEST User Stories, Gherkin AC (`Given/When/Then`), and complete `BR-04` Boundary Value Analysis (BVA) table |
| 3 | [03_API_DATA_AND_ERROR_SPEC.md](./docs/03_API_DATA_AND_ERROR_SPEC.md) | `[DEV cần BA viết]` | TT78 XML schema, PostgreSQL schema & trigger, canonical SHA-256 rules, `3A`/`3B` REST APIs, RabbitMQ DLQ, Error Catalog, `curl`/PowerShell commands |
| 4 | [04_RTM.csv](./docs/04_RTM.csv) | `[BA ↔ TEST]` | Clean Requirements Traceability Matrix mapping `FR/BR/NFR` → Code → `TC-*` IDs |
| 5 | [05_TEST_CASES.csv](./docs/05_TEST_CASES.csv) | `[TEST cần BA viết]` | RFC 4180 Test Case catalog (`TC-024`–`TC-050`) with concrete Test Data across `.NET 8`, `Java 21`, Docker, and Demo suites |
| 6 | [06_UAT_AND_DEFECT_LOG.md](./docs/06_UAT_AND_DEFECT_LOG.md) | `[BA ↔ DEV ↔ TEST]` | Defect log (`BUG-007`–`BUG-011` incl. `8.0.5` CVE fix), interactive demo script, UAT sign-off, and 5 STAR interview bullets |

### Key Project Files
- [docker-compose.yml](./docker-compose.yml) — Standalone multi-container stack (`PostgreSQL 15`, `Redis 7`, `RabbitMQ 3.13`, `3A`, `3B`)
- [init-db.sql](./init-db.sql) — PostgreSQL `uuid-ossp` initializer
- [.env.example](./.env.example) — Secret-free environment variable template
- [sample-supplier-invoice.xml](./einvoice-gateway/samples/sample-supplier-invoice.xml) — Signed Circular 78 supplier invoice sample
- [EInvoiceGateway.csproj](./einvoice-gateway/src/EInvoiceGateway.csproj) — Service 3A `.NET 8` manifest (`System.Security.Cryptography.Xml 8.0.5`)
- [pom.xml](./ap-reconciliation-engine/pom.xml) — Service 3B `Java 21 / Spring Boot 3.3.5` manifest
