# STEAM ERP — Project 3: Circular 78 E-Invoice XMLDSig & 3-Way AP Audit Engine

[![CI](https://github.com/thanhgiang6624/steam-erp-ap-reconciliation/actions/workflows/ci.yml/badge.svg)](https://github.com/thanhgiang6624/steam-erp-ap-reconciliation/actions/workflows/ci.yml)

> **Role:** Technical Business Analyst (`BA × DEV × TEST`)  
> **Bounded Context:** Part 3 of 3 in the STEAM ERP Polyglot Ecosystem (Tax Compliance, 3-Way AP Matching & Immutable Audit)  
> **Tech Stack:** `C# / .NET 8`, `Java 21 / Spring Boot 3.3.5`, `PostgreSQL 15`, `RabbitMQ 3.13`, `Redis 7`, `Docker Compose`

---

## 1. Interactive Standalone Demo (Zero Docker, Persistent State)

Launch the unified **Enterprise Light Web UI** covering Service 3A, RabbitMQ/DLQ, and Service 3B in one command using pure **Python 3 stdlib** (`decimal.Decimal`, no Docker, PostgreSQL, RabbitMQ, or Java required):

```bash
python demo/run_demo.py
# Open http://localhost:5080
```

- **Persistent Local Storage:** Every invoice, DLQ record, reconciliation result, and SHA-256 audit entry is saved atomically to `demo/data/state.json` (`.tmp` → rename) with lossless `Decimal` precision and survives restarts; click **Khôi phục dữ liệu mẫu** in the topbar to reset.
- **4 Interactive Workspaces** ([`demo/index.html`](./demo/index.html) + [`demo/run_demo.py`](./demo/run_demo.py)):
  1. **Tuition E-Invoice TT78 & Idempotency:** Issue signed Circular 78 XML (`201`), replay same key (`200`), reject negative amounts (`400`, `BUG-007`), enforce `X-Internal-Api-Key` (`401`), and preview signed XML.
  2. **Supplier XMLDSig, XSW Attack & DLQ Inspector:** Sign valid XML (`202` → auto-reconcile), tamper `<DGia>`, inject XSW `URI="#WrappedFakeNode"` (`BUG-009`), or strip `<Signature>` → `HTTP 422` + `ap.reconciliation.invoice.dlq` inspector.
  3. **3-Way AP Matching `BR-04` (`Decimal` BVA):** One-click boundary presets (`Exact 100%`, `+0.50% PASS`, `+0.51% FAIL`, `Partial GRN 8 vs 10` ignoring `ASSIGNED` GRN `BUG-011`, `Wrong Tax Code`).
  4. **SHA-256 Hash-Chain Audit & Tamper Simulator:** Inspect `GENESIS → prev_hash → current_hash`, click **Giả lập sửa DB** to see instant tampering detection at `broken_at_id`, plus slide-over JSON Envelope trace.

---

## 2. Business Problem & Ownership (`BA × DEV × TEST`)

Education and hardware procurement operations face four high-impact financial risks when processing tuition receipts and vendor VAT invoices manually: Circular 78 XML non-compliance and duplicate tax filings, supplier XML price tampering or XSW signature wrapping attacks, paying for unreceived or overbilled goods, and mutable database audit tables.

| Discipline | Concrete Deliverables Owned | Key Artifacts |
| :--- | :--- | :--- |
| **Business Analysis (`BA`)** | Specified Circular 78/2021/TT-BTC XML rules, `BR-04` `±0.5%` `BigDecimal` 3-Way Matching & BVA matrix, 8 INVEST User Stories with Gherkin ACs, and RTM. | [`docs/BRD.md`](./docs/BRD.md), [`docs/SRS.md`](./docs/SRS.md), [`docs/RTM.csv`](./docs/RTM.csv) |
| **Engineering (`DEV`)** | Built **Service 3A** (`einvoice-gateway`, `.NET 8`, `SignedXml`, Redis idempotency, RabbitMQ publisher) and **Service 3B** (`ap-reconciliation-engine`, `Java 21`, `BigDecimal` `BR-04`, 3-layer SHA-256 audit + PostgreSQL trigger). | [`docs/API_SPEC.md`](./docs/API_SPEC.md), [`EInvoiceGateway.csproj`](./einvoice-gateway/src/EInvoiceGateway.csproj), [`pom.xml`](./ap-reconciliation-engine/pom.xml) |
| **Quality Assurance (`TEST`)** | Authored 28 traceable test cases (`TC-024`–`TC-050`), resolved 5 tracked defects (`BUG-007`–`BUG-011`, incl. upgrading `System.Security.Cryptography.Xml` to `8.0.5` clearing 12 CVE warnings), and wired 3 parallel CI jobs. | [`docs/TEST_CASES.csv`](./docs/TEST_CASES.csv), [`docs/UAT_REPORT.md`](./docs/UAT_REPORT.md), [`demo/test_demo.py`](./demo/test_demo.py) |

---

## 3. Architecture & Core Business Rules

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

| Control Pillar | Service | Enforced Logic & Security | Source |
| :--- | :--- | :--- | :--- |
| **Circular 78 XMLDSig** | Service 3A (`.NET 8`) | Generates `<HDon>/<DLHDon>/<DSCKS>`, enforces `PreserveWhitespace = true`, blocks XSW non-root `<Reference URI>` (`BUG-009`), verifies X.509 signature, and rejects tampering with `HTTP 422`. | [`XmlSigningService.cs`](./einvoice-gateway/src/Services/XmlSigningService.cs) |
| **Redis Idempotency** | Service 3A (`.NET 8`) | Enforces `24h` Redis key `idempotency:einvoice:{key}` returning `201` on first issue and `200` cached replay; validates numeric bounds (`BUG-007`) and `FixedTimeEquals` API key. | [`EInvoiceController.cs`](./einvoice-gateway/src/Controllers/EInvoiceController.cs), [`RedisIdempotencyService.cs`](./einvoice-gateway/src/Services/RedisIdempotencyService.cs) |
| **`BR-04` 3-Way Matching** | Service 3B (`Java 21`) | Uses `java.math.BigDecimal` (scale `10`, `HALF_UP`), checks vendor tax code & SKU, sums strictly `DONE` GRNs (`BUG-011`), and enforces `±0.5%` price tolerance (`READY_TO_PAY` vs `PAYMENT_LOCKED`). | [`ThreeWayMatchingService.java`](./ap-reconciliation-engine/src/main/java/com/steamerp/apreconciliation/service/ThreeWayMatchingService.java) |
| **3-Layer SHA-256 Audit** | Service 3B (`Java 21`) | Insert-only Spring Data `Repository` + JPA `@Immutable`/`@PreUpdate`/`@PreRemove` + PostgreSQL trigger `trg_immutable_audit_logs_append_only` + canonical JSONB SHA-256 chain (`BUG-008`). | [`ImmutableAuditLogService.java`](./ap-reconciliation-engine/src/main/java/com/steamerp/apreconciliation/service/ImmutableAuditLogService.java), [`data.sql`](./ap-reconciliation-engine/src/main/resources/data.sql) |

---

## 4. REST API & Integration Contracts

All endpoints return **`snake_case` JSON Envelope** (`success`, `code`, `message`, `data`/`errors`, `timestamp`) (full XML schema, RabbitMQ DLQ topology, and payloads in [`docs/API_SPEC.md`](./docs/API_SPEC.md)):

| Service | Method | Endpoint | Auth | Purpose |
| :--- | :--- | :--- | :--- | :--- |
| **3A (`.NET 8 :5001`)** | `GET` | `/health` | Public | Service liveness check |
| **3A (`.NET 8 :5001`)** | `POST` | `/api/v1/einvoice/tuition/issue` | `X-Internal-Api-Key` + `X-Idempotency-Key` | Issue & sign Circular 78 tuition XML (`201` / `200` replay) |
| **3A (`.NET 8 :5001`)** | `POST` | `/api/v1/einvoice/supplier/upload-xml` | `X-Internal-Api-Key` | Verify supplier XMLDSig & publish `invoice.supplier.verified` (`202` / `422`) |
| **3A (`.NET 8 :5001`)** | `POST` | `/api/v1/einvoice/supplier/sign-sample` | `X-Internal-Api-Key` | Sign sample XML with test RSA-2048 CA ([`sample-supplier-invoice.xml`](./einvoice-gateway/samples/sample-supplier-invoice.xml)) |
| **3B (`Java 21 :8080`)** | `GET` | `/health` | Public | Service liveness check |
| **3B (`Java 21 :8080`)** | `GET` | `/api/v1/ap/reconciliations` | Internal | List all 3-way AP reconciliation results |
| **3B (`Java 21 :8080`)** | `GET` | `/api/v1/ap/reconciliations/{poNumber}` | Internal | Query reconciliation results by PO number |
| **3B (`Java 21 :8080`)** | `GET` | `/api/v1/ap/audit-logs` | Internal | List ordered append-only `immutable_audit_logs` |
| **3B (`Java 21 :8080`)** | `GET` | `/api/v1/ap/audit-logs/verify-chain` | Internal | Recompute & verify SHA-256 hash chain from `GENESIS_0000...` |

---

## 5. Full Production Stack (Docker Compose)

Run all 5 containers (`PostgreSQL 15`, `Redis 7`, `RabbitMQ 3.13`, `einvoice-gateway`, `ap-reconciliation-engine`) via [`docker-compose.yml`](./docker-compose.yml) and [`init-db.sql`](./init-db.sql):

```bash
cp .env.example .env
docker compose up --build -d
curl http://localhost:5001/health
curl http://localhost:8080/health
curl http://localhost:8080/api/v1/ap/audit-logs/verify-chain
```

> **RabbitMQ Management UI:** `http://localhost:15672` · **Swagger UI (Dev):** `http://localhost:5001/swagger`

---

## 6. Automated Test Suites

All 3 test suites execute in parallel on every push in [`.github/workflows/ci.yml`](./.github/workflows/ci.yml):

| Suite | Command | Verified Coverage |
| :--- | :--- | :--- |
| **Service 3A (`.NET 8`)** | `dotnet run --project einvoice-gateway/tests/EInvoiceGateway.Tests/EInvoiceGateway.Tests.csproj` | **8/8 tests** (`0` warnings, `0` errors): TT78 signing, Redis `201`/`200` replay, `BUG-007` bounds, `401` auth, XMLDSig/XSW `BUG-009`, CVE `8.0.5` (`BUG-010`) |
| **Service 3B (`Java 21 / JUnit 5`)** | `cd ap-reconciliation-engine && mvn -B test` | **9 `@Test` methods**: `±0.5%` BVA, `DONE`-only GRN (`BUG-011`), tax/SKU mismatch, `invoice_uuid` dedup, SHA-256 chain & JSONB canonicalization (`BUG-008`) |
| **Standalone Demo (`Python 3`)** | `python -m unittest discover -s demo -v` | **8/8 tests** ([`demo/test_demo.py`](./demo/test_demo.py)): `/health`, `401`, `201`/`200` replay, `400` bounds, XML `202`/`422` + DLQ, `BR-04` BVA, SHA-256 tamper & atomic restart persistence |

---

## 7. BA / DEV / TEST Documentation Index

| # | Document | Discipline | Scope & Deliverables |
| :-: | :--- | :--- | :--- |
| 1 | [`docs/BRD.md`](./docs/BRD.md) | `BA` | Compliance Drivers (Circular 78, Decree 123, XMLDSig, `BR-04`, SHA-256), KPIs, Scope (In/Out), RACI, E2E Mermaid Flow & NFRs |
| 2 | [`docs/SRS.md`](./docs/SRS.md) | `BA` | 8 INVEST User Stories, Gherkin AC (`Given/When/Then`) & Complete `BR-04` Boundary Value Analysis (BVA) Table |
| 3 | [`docs/API_SPEC.md`](./docs/API_SPEC.md) | `DEV / BA` | Circular 78 XML Schema, PostgreSQL Schema & Trigger, Canonical SHA-256 Rules, `3A`/`3B` REST APIs, RabbitMQ DLQ & Error Catalog |
| 4 | [`docs/RTM.csv`](./docs/RTM.csv) | `BA ↔ TEST` | Requirements Traceability Matrix (`FR`/`BR`/`NFR` → Service/Class → `TC-*` IDs) |
| 5 | [`docs/TEST_CASES.csv`](./docs/TEST_CASES.csv) | `TEST` | 28 Functional, BVA, XMLDSig Security, DLQ & Hash-Chain Test Cases with Concrete Test Data (RFC 4180) |
| 6 | [`docs/UAT_REPORT.md`](./docs/UAT_REPORT.md) | `BA ↔ DEV ↔ TEST` | Defect Log (`BUG-007`–`BUG-011`, incl. `8.0.5` CVE Fix), Live Demo Script, UAT Sign-Off, Security Audit & 5 STAR Interview Bullets |

**CI Pipeline:** [`.github/workflows/ci.yml`](./.github/workflows/ci.yml)
