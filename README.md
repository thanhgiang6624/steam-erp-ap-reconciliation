# Project 3: E-Invoice Gateway & 3-Way AP Reconciliation Engine

Dự án 3 thuộc hệ sinh thái **STEAM ERP Ecosystem**, gồm hai microservice tài chính và kiểm toán độc lập:

1. **Service 3A — `einvoice-gateway` (`C# / .NET 8 Web API`, port `5001`):**
   - Phát hành và ký số XMLDSig Hóa đơn điện tử học phí theo chuẩn Thông tư 78 (`POST /api/v1/einvoice/tuition/issue`) với cơ chế Idempotency trên Redis (`idempotency:einvoice:{key}`).
   - Tiếp nhận hóa đơn XML đầu vào từ Nhà cung cấp (`POST /api/v1/einvoice/supplier/upload-xml`), xác thực chữ ký số XMLDSig nhúng trong `<KeyInfo>`, tính `raw_xml_hash` (`sha256:...`), từ chối (`HTTP 422 ERR_INVALID_XML_SIGNATURE`) nếu file bị chỉnh sửa, và đẩy sự kiện chuẩn hóa `invoice.supplier.verified` lên RabbitMQ.
   - Cung cấp endpoint ký mẫu (`POST /api/v1/einvoice/supplier/sign-sample`) bằng chứng thư số RSA-2048 tự ký trong bộ nhớ (`CN=STEAM ERP E-Invoice Test CA`) phục vụ kiểm thử E2E không cần USB Token vật lý.

2. **Service 3B — `ap-reconciliation-engine` (`Java 21 / Spring Boot 3`, port `8080`):**
   - Tiêu thụ sự kiện `invoice.supplier.verified` từ hàng đợi RabbitMQ `ap.reconciliation.invoice.queue` (có Dead-Letter Queue `ap.reconciliation.invoice.dlq`).
   - Truy vấn dữ liệu PO và GRN từ Odoo Core (`GET /api/v1/erp/procurement/po-grn-summary/{po_number}`).
   - Chạy thuật toán đối soát 3 chiều **BR-04** (`ThreeWayMatchingService`) bằng `BigDecimal`.
   - Lưu vết kiểm toán bất biến vào bảng `immutable_audit_logs` theo chuỗi băm **SHA-256 Hash-Chaining** (`previous_hash -> current_hash`), có trigger PostgreSQL chặn `UPDATE`/`DELETE`.
   - Gọi callback cập nhật trạng thái công nợ về Odoo (`POST /api/v1/erp/procurement/reconciliation-callback`) và gửi cảnh báo sai lệch qua Omnichannel Hub (`POST /api/v1/hub/notifications/asset-maintenance`).

---

## Cấu trúc thư mục

```text
project-3-ap-reconciliation/
├── einvoice-gateway/                 # Service 3A (C# / .NET 8)
│   ├── Dockerfile
│   ├── samples/
│   │   └── sample-supplier-invoice.xml
│   └── src/
│       ├── EInvoiceGateway.csproj
│       ├── Program.cs
│       ├── appsettings.json
│       ├── appsettings.Development.json
│       ├── Controllers/EInvoiceController.cs
│       ├── Middleware/InternalApiKeyMiddleware.cs
│       ├── Models/
│       └── Services/
├── ap-reconciliation-engine/         # Service 3B (Java 21 / Spring Boot 3)
│   ├── Dockerfile
│   ├── pom.xml
│   └── src/main/
│       ├── java/com/steamerp/apreconciliation/
│       └── resources/
│           ├── application.yml
│           └── data.sql
├── docs/
│   └── RECONCILIATION_RULES.md
└── README.md
```

---

## Danh sách Endpoints chính

### Service 3A (`einvoice-gateway` — Port `5001`)

| Method | Path | Header bắt buộc | Mô tả |
| :--- | :--- | :--- | :--- |
| `GET` | `/health` | — | Kiểm tra trạng thái sống của service |
| `POST` | `/api/v1/einvoice/tuition/issue` | `X-Internal-Api-Key`, `X-Idempotency-Key` | Phát hành & ký số HĐĐT học phí (HTTP 201 / HTTP 200 replay) |
| `POST` | `/api/v1/einvoice/supplier/upload-xml` | `X-Internal-Api-Key` | Xác thực XMLDSig hóa đơn NCC & đẩy RabbitMQ (`HTTP 202` / `HTTP 422`) |
| `POST` | `/api/v1/einvoice/supplier/sign-sample` | `X-Internal-Api-Key` | Ký mẫu XML hóa đơn NCC bằng chứng thư nội bộ |

### Service 3B (`ap-reconciliation-engine` — Port `8080`)

| Method | Path | Mô tả |
| :--- | :--- | :--- |
| `GET` | `/health` | Kiểm tra trạng thái sống của service |
| `GET` | `/api/v1/ap/reconciliations` | Danh sách kết quả đối soát 3 chiều |
| `GET` | `/api/v1/ap/reconciliations/{poNumber}` | Tra cứu kết quả đối soát theo mã PO |
| `GET` | `/api/v1/ap/audit-logs` | Danh sách bản ghi kiểm toán bất biến |
| `GET` | `/api/v1/ap/audit-logs/verify-chain` | Kiểm tra toàn vẹn chuỗi băm SHA-256 trên toàn bộ `immutable_audit_logs` |

---

## Kiểm thử nhanh (Build & Run)

```bash
# Build Service 3A (.NET 8)
cd project-3-ap-reconciliation/einvoice-gateway
dotnet build src/EInvoiceGateway.csproj

# Build Service 3B (Java 21 / Maven)
cd project-3-ap-reconciliation/ap-reconciliation-engine
mvn clean package -DskipTests

# Hoặc chạy toàn cụm bằng Docker Compose tại root repo
docker compose up --build einvoice-gateway ap-reconciliation-engine
```

Chi tiết quy tắc đối soát **BR-04**, luồng xác thực **XMLDSig**, và cơ chế **SHA-256 Hash-Chaining** xem tại [RECONCILIATION_RULES.md](./docs/RECONCILIATION_RULES.md).
