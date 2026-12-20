# User Stories, Acceptance Criteria & Boundary Value Analysis — Financial Compliance & 3-Way AP Reconciliation

**Document ID:** `US-FIN-2026-03`  
**Project:** `project-3-ap-reconciliation` (`einvoice-gateway` + `ap-reconciliation-engine`)  
**Companion Specifications:** [BRD_FINANCE_COMPLIANCE.md](./BRD_FINANCE_COMPLIANCE.md) | [RECONCILIATION_RULES.md](./RECONCILIATION_RULES.md) | [RTM_FINANCE.csv](./RTM_FINANCE.csv) | [TEST_CASES_FINANCE.csv](./TEST_CASES_FINANCE.csv) | [ERROR_CODE_CATALOG.csv](./ERROR_CODE_CATALOG.csv)

> **Notation Note:** Source code paths outside `./docs/` are written as inline code references relative to the `project-3-ap-reconciliation/` repository root to preserve standalone repository hygiene.

---

## 1. INVEST Quality & Story Inventory

All 8 User Stories follow the **INVEST** framework (Independent, Negotiable, Valuable, Estimable, Small, Testable) and map directly to verified or defined requirements, implementation classes, and `TC-*` test cases.

| Story ID | Persona | Capability | Requirement IDs | Service | Mapped Test IDs |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **US-FIN-01** | Finance / Billing Operator | Issue Circular 78 signed tuition e-invoices with sequential numbering | `BR-FIN-01`, `FR-FIN-02`, `NFR-FIN-01`, `NFR-FIN-05` | `einvoice-gateway` (`.NET 8`) | `TC-024`, `TC-026`, `TC-027` |
| **US-FIN-02** | Odoo Core ERP Integration | Replay tuition invoice requests safely via Redis idempotency | `FR-FIN-01`, `NFR-FIN-04` | `einvoice-gateway` (`.NET 8`) | `TC-025` |
| **US-FIN-03** | Security & Compliance Officer | Reject tampered, unsigned, or XSW-manipulated supplier XML (`HTTP 422`) | `BR-FIN-02`, `FR-FIN-03`, `NFR-FIN-02` | `einvoice-gateway` (`.NET 8`) | `TC-028`, `TC-029`, `TC-030`, `TC-031`, `TC-045` |
| **US-FIN-04** | Platform Reliability Engineer | Isolate unprocessable invoice events in RabbitMQ DLQ & deduplicate consumers | `FR-FIN-04`, `FR-FIN-05` | Both (`3A` + `3B`) | `TC-038`, `TC-039` |
| **US-FIN-05** | Accounts Payable Specialist | Execute `BR-04` `BigDecimal` 3-way unit price tolerance matching (`±0.5%`) | `BR-FIN-05`, `NFR-FIN-05` | `ap-reconciliation-engine` (`Java 21`) | `TC-032`, `TC-033`, `TC-034` |
| **US-FIN-06** | Procurement & Fraud Control | Block mismatched vendor tax codes and off-PO SKUs before approval | `BR-FIN-03`, `FR-FIN-06` | `ap-reconciliation-engine` (`Java 21`) | `TC-037`, `TC-038` |
| **US-FIN-07** | Warehouse & AP Controller | Aggregate received quantities strictly from `DONE` GRNs (ignore `ASSIGNED`) | `BR-FIN-04`, `FR-FIN-06` | `ap-reconciliation-engine` (`Java 21`) | `TC-035`, `TC-036` |
| **US-FIN-08** | Chief Accountant / External Auditor | Enforce 3-layer append-only SHA-256 hash-chained audit trail & `verify-chain` | `BR-FIN-06`, `FR-FIN-07` | `ap-reconciliation-engine` (`Java 21`) | `TC-040`, `TC-041`, `TC-042`, `TC-043`, `TC-044` |

---

## 2. User Stories & Gherkin Acceptance Criteria

### US-FIN-01 — Circular 78 Tuition E-Invoice Issuance & Security Bounds
> **As a** Finance / Billing Operator,  
> **I want** `einvoice-gateway` to generate Circular 78-compliant XML (`<HDon>/<DLHDon>/<DSCKS>`), sign it with RSA-SHA256 XMLDSig, reject invalid numeric bounds, and enforce internal API-key authentication,  
> **So that** every tuition invoice is legally valid, sequentially numbered, and protected against unauthorized or malformed filings.

- **Implementation:** `einvoice-gateway/src/Controllers/EInvoiceController.cs` (`IssueTuitionInvoice`), `einvoice-gateway/src/Services/XmlSigningService.cs` (`IssueAndSignTuitionInvoiceAsync`), `einvoice-gateway/src/Middleware/InternalApiKeyMiddleware.cs`, `einvoice-gateway/src/Services/CertificateProvider.cs`.
- **Related Defect Fixed:** `BUG-007` (numeric bounds validation).

```gherkin
Feature: Circular 78 Tuition E-Invoice Issuance

  @TC-024 @BR-FIN-01
  Scenario: Issue and sign a valid Circular 78 tuition e-invoice
    Given an in-memory RSA-2048 CA or configured PFX certificate is loaded
    And a valid TuitionInvoiceIssueRequest with sequence number 128 is submitted
    When XmlSigningService.IssueAndSignTuitionInvoiceAsync executes
    Then the response returns invoice_template "1C26TAA", invoice_number "0000128", and lookup_code prefixed with "TRACUU-"
    And the signed XML file is written to disk containing <HDon>, <DLHDon Id="HDon_0000128">, <DSCKS>, and <Signature>

  @TC-026 @FR-FIN-02 @BUG-007
  Scenario: Reject negative total_amount and zero line quantity
    Given EInvoiceController is initialized with valid dependencies
    When POST /api/v1/einvoice/tuition/issue is called with total_amount = -100 and items[0].quantity = 0
    Then the API returns HTTP 400 Bad Request with envelope code "ERR_INVALID_INVOICE_PAYLOAD"
    And the errors array contains at least 2 field-level entries (total_amount and items[0].quantity)

  @TC-027 @NFR-FIN-01
  Scenario: Block missing or incorrect X-Internal-Api-Key
    Given INTERNAL_SERVICE_SECRET is configured to "secret_2026"
    When a request hits /api/v1/einvoice/tuition/issue without X-Internal-Api-Key or with an invalid key
    Then InternalApiKeyMiddleware returns HTTP 401 Unauthorized with code "ERR_UNAUTHORIZED"
    And the downstream controller is never invoked
    When the request provides X-Internal-Api-Key equal to "secret_2026" (verified via FixedTimeEquals)
    Then the middleware forwards the request to the next pipeline step
```

---

### US-FIN-02 — Redis Idempotency & Safe Tuition Invoice Replay
> **As an** Odoo Core ERP integration workflow,  
> **I want** duplicate tuition invoice issuance calls sharing the same `X-Idempotency-Key` (or body `idempotency_key`) to return the original cached result from Redis instead of issuing a second invoice,  
> **So that** network retries or timeout storms never create duplicate 7-digit tax invoice numbers.

- **Implementation:** `einvoice-gateway/src/Services/RedisIdempotencyService.cs` (`idempotency:einvoice:{key}`, 24h TTL, sequence key `seq:einvoice:tuition`), `einvoice-gateway/src/Controllers/EInvoiceController.cs`.

```gherkin
Feature: Idempotent Tuition Invoice Issuance

  @TC-025 @FR-FIN-01
  Scenario: Replay cached tuition e-invoice response with HTTP 200
    Given Redis idempotency storage is available for prefix "idempotency:einvoice:"
    When POST /api/v1/einvoice/tuition/issue is sent with key "INV-SO-2026-01042" for the first time
    Then the API returns HTTP 201 Created with code "EINVOICE_ISSUED" and stores the serialized response for 24 hours
    When the exact same request with key "INV-SO-2026-01042" is replayed
    Then the API returns HTTP 200 OK with code "EINVOICE_ISSUED"
    And invoice_number and lookup_code match the original HTTP 201 response without incrementing seq:einvoice:tuition
```

---

### US-FIN-03 — Supplier XMLDSig Anti-Tamper & Anti-XSW Rejection
> **As a** Security & Compliance Officer,  
> **I want** `einvoice-gateway` to verify embedded X.509 RSA-SHA256 signatures, compute `raw_xml_hash`, block XML Signature Wrapping (XSW) attacks, and reject invalid payloads with `HTTP 422`,  
> **So that** altered unit prices, unsigned documents, or wrapped XML nodes can never enter the Accounts Payable reconciliation queue.

- **Implementation:** `einvoice-gateway/src/Services/XmlSigningService.cs` (`VerifyAndParseSupplierInvoice`, `HasWholeDocumentReference`, `SignSampleSupplierXml`), `einvoice-gateway/src/Controllers/EInvoiceController.cs` (`UploadSupplierXml`), `einvoice-gateway/src/EInvoiceGateway.csproj` (`System.Security.Cryptography.Xml` `8.0.5`).
- **Related Defects Fixed:** `BUG-009` (XSW root reference guard), `BUG-010` (12 NuGet `NU1903` CVEs fixed).

```gherkin
Feature: Supplier XMLDSig Verification and XSW Protection

  @TC-028 @BR-FIN-02 @FR-FIN-03
  Scenario: Round-trip sample signing and valid XMLDSig verification
    Given a valid unsigned Circular 78 supplier invoice XML for PO-2026-0031 and seller MST 0108889999
    When the XML is signed via POST /api/v1/einvoice/supplier/sign-sample
    And uploaded to POST /api/v1/einvoice/supplier/upload-xml
    Then VerifyAndParseSupplierInvoice returns isValid = true
    And the extracted payload contains po_reference "PO-2026-0031", seller.tax_code "0108889999", quantity 10, unit_price 11500000
    And raw_xml_hash begins with "sha256:"
    And the API returns HTTP 202 Accepted with code "SUPPLIER_INVOICE_VERIFIED"

  @TC-029 @BR-FIN-02
  Scenario: Reject tampered unit price (<DGia>)
    Given a validly signed supplier XML where <DGia> is 11500000
    When <DGia> is modified to 12500000 after signing and submitted for verification
    Then VerifyAndParseSupplierInvoice returns isValid = false and payload = null
    And the HTTP endpoint returns HTTP 422 Unprocessable Entity with code "ERR_INVALID_XML_SIGNATURE"
    And no event is published to erp.finance.exchange

  @TC-030 @BR-FIN-02
  Scenario: Reject unsigned supplier XML
    Given a well-formed Circular 78 supplier XML without a <Signature> element
    When VerifyAndParseSupplierInvoice runs
    Then it returns isValid = false with error detail containing "Missing XMLDSig"
    And the HTTP endpoint returns HTTP 422 with code "ERR_INVALID_XML_SIGNATURE"

  @TC-031 @BR-FIN-02 @BUG-009
  Scenario: Reject XML Signature Wrapping (XSW) and malformed XML safely
    Given a malformed XML string "<HDon><broken"
    When VerifyAndParseSupplierInvoice runs
    Then it returns isValid = false without throwing an unhandled exception
    Given a signed XML whose <Reference URI> is altered to "#WrappedFakeNode"
    When HasWholeDocumentReference checks for empty URI or prefix "#HDon"
    Then it returns false and rejects the document with "XMLDSig signature does not cover the root invoice document."
```

---

### US-FIN-04 — RabbitMQ DLQ Resilience & Consumer Deduplication
> **As a** Platform Reliability Engineer,  
> **I want** unprocessable reconciliation events to route automatically to a Dead-Letter Queue (`ap.reconciliation.invoice.dlq`) without infinite requeue loops, and duplicate `invoice_uuid` deliveries to be skipped cleanly,  
> **So that** poison messages never stall AP processing and at-least-once broker delivery never double-processes an invoice.

- **Implementation:** `einvoice-gateway/src/Services/RabbitMqPublisherService.cs`, `ap-reconciliation-engine/src/main/java/com/steamerp/apreconciliation/config/RabbitMqConfig.java`, `ap-reconciliation-engine/src/main/java/com/steamerp/apreconciliation/service/ReconciliationOrchestratorService.java`.

```gherkin
Feature: Event Resilience via Dead-Letter Queue and Consumer Deduplication

  @TC-038 @FR-FIN-05 @FR-FIN-06
  Scenario: Skip duplicate invoice_uuid without calling Odoo
    Given supplier_invoices already contains a record with invoice_uuid "INV-DUP-01"
    When ReconciliationOrchestratorService.processSupplierInvoice receives an event for "INV-DUP-01"
    Then processing returns immediately without invoking OdooIntegrationClient.getPoGrnSummary
    And no duplicate ReconciliationResult or ImmutableAuditLog is created

  @TC-039 @FR-FIN-04
  Scenario: Route rejected poison payload to Dead-Letter Queue
    Given RabbitMQ 3.13 is running with erp.finance.exchange, erp.finance.dlx, and defaultRequeueRejected = false
    When a malformed JSON payload is published to ap.reconciliation.invoice.queue
    Then the Spring AMQP listener rejects the message without requeue
    And RabbitMQ routes it via exchange "erp.finance.dlx" and routing key "invoice.supplier.failed" into "ap.reconciliation.invoice.dlq"
```

---

### US-FIN-05 — `BR-04` `BigDecimal` 3-Way Unit Price Tolerance Matching (`±0.5%`)
> **As an** Accounts Payable Specialist,  
> **I want** the engine to compare invoice unit prices against Purchase Order unit prices using exact `java.math.BigDecimal` arithmetic with a strict `±0.5%` tolerance (`erp.price-tolerance-percent = 0.5`),  
> **So that** minor rounding differences auto-approve as `READY_TO_PAY` while unauthorized markups or anomalous underbilling trigger `PAYMENT_LOCKED`.

- **Implementation:** `ap-reconciliation-engine/src/main/java/com/steamerp/apreconciliation/service/ThreeWayMatchingService.java` (`maxPriceToleranceRatio = 0.005`, scale `10`, `RoundingMode.HALF_UP`).

```gherkin
Feature: BR-04 BigDecimal Unit Price Tolerance Matching

  @TC-032 @BR-FIN-04
  Scenario: Exact 3-way match authorizes payment
    Given PO-2026-0031 has vendor_tax_code "0108889999", SKU "KIT-SPIKE-PRIME", qty 10, unit_price 11500000
    And a DONE GRN "WH/IN/00045" records received_qty 10
    When an invoice arrives for qty 10 and unit_price 11500000
    Then match_status is "MATCHED", payment_authorization is "READY_TO_PAY", and discrepancies is empty

  @TC-033 @BR-FIN-05
  Scenario Outline: Unit price at exact ±0.50% boundary matches cleanly
    Given PO unit price is 10000000 VND and DONE GRN received_qty is 10
    When the invoice unit price is <invoice_price> VND (<variance>)
    Then match_status is "MATCHED" and payment_authorization is "READY_TO_PAY"

    Examples:
      | invoice_price | variance |
      | 10050000      | +0.50%   |
      | 9950000       | -0.50%   |

  @TC-034 @BR-FIN-05
  Scenario Outline: Unit price beyond ±0.50% locks payment
    Given PO unit price is 10000000 VND and DONE GRN received_qty is 10
    When the invoice unit price is <invoice_price> VND (<variance>)
    Then match_status is "DISCREPANCY" and payment_authorization is "PAYMENT_LOCKED"
    And discrepancies includes reason "PRICE_EXCEEDS_TOLERANCE"

    Examples:
      | invoice_price | variance |
      | 10051000      | +0.51%   |
      | 9949000       | -0.51%   |
```

---

### US-FIN-06 — Vendor Tax Code & PO Product Existence Checks
> **As a** Procurement & Fraud Control Analyst,  
> **I want** every supplier invoice to validate seller tax code (`MST`) against the PO and confirm every invoiced SKU exists on the PO, alerting the Chief Accountant on mismatch,  
> **So that** shell-vendor billing or unapproved product substitutions cannot bypass procurement controls.

- **Implementation:** `ThreeWayMatchingService.java`, `ReconciliationOrchestratorService.java`, `OmnichannelNotificationClient.java`.

```gherkin
Feature: Vendor Tax Code and PO Line Item Validation

  @TC-037 @BR-FIN-03
  Scenario: Flag mismatched vendor tax code and unknown SKU simultaneously
    Given PO-2026-0031 expects vendor_tax_code "0108889999" and only SKU "KIT-SPIKE-PRIME"
    When an invoice arrives with seller.tax_code "0109999999" and product_code "UNKNOWN-ITEM"
    Then match_status is "DISCREPANCY" and payment_authorization is "PAYMENT_LOCKED"
    And discrepancies contains 2 items: "VENDOR_TAX_CODE_MISMATCH" and "PRODUCT_NOT_ON_PO"

  @TC-038 @FR-FIN-06
  Scenario: Send PAYMENT_LOCKED callback and Hub discrepancy alert
    Given a supplier invoice "INV-DISC-01" produces match_status "DISCREPANCY"
    When ReconciliationOrchestratorService completes matching
    Then OdooIntegrationClient.sendReconciliationCallback is called with payment_authorization "PAYMENT_LOCKED" and audit_hash
    And OmnichannelNotificationClient.sendDiscrepancyAlert dispatches an "AP_RECONCILIATION_DISCREPANCY" alert (non-fatal on Hub outage)
```

---

### US-FIN-07 — `DONE`-Only GRN Aggregation & Partial Delivery Protection
> **As a** Warehouse & AP Controller,  
> **I want** received quantities summed exclusively across Goods Receipt Notes in `state = 'DONE'` (ignoring `ASSIGNED`/`DRAFT` GRNs) and split invoice lines accumulated per SKU,  
> **So that** the company never pays for stock still in transit or partially delivered.

- **Implementation:** `ThreeWayMatchingService.java` (lines 58–69 & 85–118).
- **Related Defect Fixed:** `BUG-011` (`ASSIGNED` GRN filtering).

```gherkin
Feature: DONE-Only GRN Aggregation and Partial Delivery Control

  @TC-035 @BR-FIN-04 @BUG-011
  Scenario: Aggregate split DONE GRNs and exclude ASSIGNED GRNs
    Given PO-2026-0031 orders qty 10 of "KIT-SPIKE-PRIME"
    When DONE GRNs are 5 + 5 and an ASSIGNED GRN is 4, and INV bills qty 10
    Then total DONE received quantity equals 10 and match_status is "MATCHED"
    When DONE GRN is 5 and ASSIGNED GRN is 5, and INV bills qty 10
    Then total DONE received quantity equals 5, match_status is "DISCREPANCY", and reason is "QUANTITY_EXCEEDS_GRN"

  @TC-036 @BR-FIN-04
  Scenario: Block full billing against a partial DONE GRN
    Given PO-2026-0031 orders qty 10 and partial DONE GRN "WH/IN/00046" records received_qty 8
    When INV bills qty 10 of "KIT-SPIKE-PRIME"
    Then match_status is "DISCREPANCY", payment_authorization is "PAYMENT_LOCKED"
    And discrepancies includes reason "QUANTITY_EXCEEDS_GRN" with grn_qty 8 and inv_qty 10
```

---

### US-FIN-08 — 3-Layer Immutable Audit Trail & SHA-256 Chain Verification
> **As a** Chief Accountant / External Auditor,  
> **I want** every reconciliation decision persisted in an append-only table protected at the Repository, JPA, and PostgreSQL Trigger layers, chained via canonical SHA-256 hashes verifiable on demand via `GET /api/v1/ap/audit-logs/verify-chain`,  
> **So that** any retroactive SQL tampering is both prevented and cryptographically detectable.

- **Implementation:** `ImmutableAuditLogRepository.java`, `ImmutableAuditLog.java`, `ap-reconciliation-engine/src/main/resources/data.sql`, `ImmutableAuditLogService.java`, `ReconciliationController.java`.
- **Related Defect Fixed:** `BUG-008` (JSONB numeric canonicalization).

```gherkin
Feature: 3-Layer Immutable Audit Trail and Hash-Chain Verification

  @TC-040 @BR-FIN-06
  Scenario: Build a valid sequential SHA-256 hash chain from GENESIS
    Given immutable_audit_logs is empty
    When 3 consecutive audit entries are recorded via ImmutableAuditLogService.recordAuditLog
    Then entry #1 has previous_hash equal to "GENESIS_0000...0000"
    And entry #2 links to entry #1's current_hash, and entry #3 links to entry #2's current_hash
    And verifyChainIntegrity returns valid = true and total_records = 3

  @TC-041 @BR-FIN-06
  Scenario: Detect tampered snapshot_after in the middle of the chain
    Given 3 sequential audit entries are stored
    When entry #2's snapshot_after is altered from status "DISCREPANCY" to "MATCHED"
    Then verifyChainIntegrity returns valid = false and broken_at_id = 2

  @TC-042 @BR-FIN-06
  Scenario: PostgreSQL trigger blocks direct SQL UPDATE and DELETE
    Given data.sql installed trigger "trg_immutable_audit_logs_append_only" on immutable_audit_logs
    When a privileged SQL user executes UPDATE or DELETE on immutable_audit_logs
    Then PostgreSQL raises exception "immutable_audit_logs is append-only: UPDATE and DELETE operations are strictly prohibited"

  @TC-043 @FR-FIN-07 @BUG-008
  Scenario: Canonicalize numeric scale across PostgreSQL JSONB round-trips
    Given an audit record was hashed with snapshot_before.unit_price = BigDecimal("11500000")
    When PostgreSQL JSONB deserializes it back as BigDecimal("11500000.00")
    Then normalizeForCanonicalJson applies stripTrailingZeros().toPlainString() and TreeMap sorting
    And verifyChainIntegrity returns valid = true without false-positive tampering alerts

  @TC-044 @FR-FIN-07
  Scenario: Query chain integrity via REST API
    Given ap-reconciliation-engine is running with valid audit records
    When GET /api/v1/ap/audit-logs/verify-chain is called
    Then the API returns HTTP 200 with code "AUDIT_CHAIN_VALID" and data.valid = true
```

---

## 3. Boundary Value Analysis (BVA) Table — `BR-04` 3-Way Matching

Baseline PO used in `ThreeWayMatchingServiceTest.java`:
- **Price Tolerance Tests (`TC-033`, `TC-034`):** `PO.unit_price = 10,000,000 VND`, `maxPriceToleranceRatio = 0.005` (`0.5%`, `BigDecimal` scale `10`, `RoundingMode.HALF_UP`).
- **Quantity / GRN Tests (`TC-035`, `TC-036`):** `PO.ordered_qty = 10`, `INV.quantity = 10`, `PO.unit_price = 11,500,000 VND`.

| Dimension | BVA Point | Input Values | Computed `BigDecimal` Ratio / Sum | Expected Outcome | Discrepancy Reason | Test ID |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| **Unit Price** | Below lower bound (`-0.51%`) | `INV = 9,949,000` vs `PO = 10,000,000` | `51,000 / 10,000,000 = 0.0051000000` (`> 0.005`) | `DISCREPANCY` / `PAYMENT_LOCKED` | `PRICE_EXCEEDS_TOLERANCE` | `TC-034` |
| **Unit Price** | Exact lower bound (`-0.50%`) | `INV = 9,950,000` vs `PO = 10,000,000` | `50,000 / 10,000,000 = 0.0050000000` (`<= 0.005`) | `MATCHED` / `READY_TO_PAY` | *(none)* | `TC-033` |
| **Unit Price** | Nominal exact match (`0.00%`) | `INV = 11,500,000` vs `PO = 11,500,000` | `0 / 11,500,000 = 0.0000000000` (`<= 0.005`) | `MATCHED` / `READY_TO_PAY` | *(none)* | `TC-032` |
| **Unit Price** | Exact upper bound (`+0.50%`) | `INV = 10,050,000` vs `PO = 10,000,000` | `50,000 / 10,000,000 = 0.0050000000` (`<= 0.005`) | `MATCHED` / `READY_TO_PAY` | *(none)* | `TC-033` |
| **Unit Price** | Above upper bound (`+0.51%`) | `INV = 10,051,000` vs `PO = 10,000,000` | `51,000 / 10,000,000 = 0.0051000000` (`> 0.005`) | `DISCREPANCY` / `PAYMENT_LOCKED` | `PRICE_EXCEEDS_TOLERANCE` | `TC-034` |
| **GRN Qty** | Partial `DONE` GRN (`8 vs 10`) | `GRN(DONE) = 8`, `INV = 10` | `10 > 8` | `DISCREPANCY` / `PAYMENT_LOCKED` | `QUANTITY_EXCEEDS_GRN` | `TC-036` |
| **GRN State** | Split `DONE` + extra `ASSIGNED` | `GRN(DONE) = 5 + 5`, `GRN(ASSIGNED) = 4`, `INV = 10` | `DONE sum = 10`; `10 <= 10` (`ASSIGNED` ignored) | `MATCHED` / `READY_TO_PAY` | *(none)* | `TC-035` |
| **GRN State** | `DONE` short + `ASSIGNED` remainder | `GRN(DONE) = 5`, `GRN(ASSIGNED) = 5`, `INV = 10` | `DONE sum = 5`; `10 > 5` (`ASSIGNED` ignored) | `DISCREPANCY` / `PAYMENT_LOCKED` | `QUANTITY_EXCEEDS_GRN` | `TC-035` |
| **Tuition Bounds** | Negative total / zero qty | `total_amount = -100`, `quantity = 0` | `total < 0`, `qty <= 0` | `HTTP 400 Bad Request` | `ERR_INVALID_INVOICE_PAYLOAD` | `TC-026` |

> **Edge Case Note (Zero PO Unit Price):** In `ThreeWayMatchingService.java` (line 122), if `PO.unit_price <= 0`, division is bypassed and an exact equality check (`invUnitPrice.compareTo(poUnitPrice) != 0`) prevents `ArithmeticException` (division by zero).
