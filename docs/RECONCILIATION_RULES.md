# RECONCILIATION_RULES.md — QUY TẮC ĐỐI SOÁT 3 CHIỀU, XMLDSig & AUDIT HASH-CHAINING

Tài liệu đặc tả chi tiết các quy tắc mật mã học, kiểm tra tính toàn vẹn dữ liệu và thuật toán đối soát công nợ nhà cung cấp (**BR-04**) trong `project-3-ap-reconciliation`.

---

## 1. LUỒNG XÁC THỰC CHỮ KÝ SỐ XMLDSig (SERVICE 3A: C# / .NET 8)

Service `einvoice-gateway` xử lý hóa đơn điện tử theo chuẩn Thông tư 78 bằng `System.Security.Cryptography.Xml.SignedXml` với cấu hình `PreserveWhitespace = true`:

1. **Tiếp nhận & Tính Hash gốc:**
   - Nhận file XML qua `multipart/form-data` (`file`) hoặc raw body (`application/xml`, `text/xml`).
   - Tính `raw_xml_hash = "sha256:" + SHA256(rawBytes).ToLowerHex()`.
2. **Kiểm tra cấu trúc & Chữ ký nhúng:**
   - Tìm thẻ `<Signature xmlns="http://www.w3.org/2000/09/xmldsig#">`.
   - Kiểm tra `<Reference>` phải tham chiếu toàn bộ chứng từ hóa đơn (`Uri=""` hoặc `#HDon...`) để chống tấn công XML Signature Wrapping (XSW).
   - Trích xuất chứng thư số `X509Certificate2` từ `<KeyInfo><X509Data><X509Certificate>`.
   - Gọi `signedXml.CheckSignature(embeddedCert, verifySignatureOnly: true)`.
3. **Phân nhánh kết quả:**
   - **Không hợp lệ / bị sửa đổi nội dung:** Trả về `HTTP 422 Unprocessable Entity` với mã `ERR_INVALID_XML_SIGNATURE` và **tuyệt đối không** đẩy bản tin lên RabbitMQ.
   - **Hợp lệ:** Chuẩn hóa dữ liệu thành sự kiện `invoice.supplier.verified` và đẩy lên Exchange `erp.finance.exchange` (Routing Key `invoice.supplier.verified`), trả về `HTTP 202 Accepted`.

---

## 2. THUẬT TOÁN ĐỐI SOÁT 3 CHIỀU — BR-04 (SERVICE 3B: JAVA / SPRING BOOT)

Tất cả phép tính tài chính sử dụng `java.math.BigDecimal` để tránh sai số dấu phẩy động. Với mỗi hóa đơn nhà cung cấp (`INV`) tham chiếu tới đơn mua hàng (`PO`) và tập các phiếu nhập kho (`GRN`):

### 2.1. Kiểm tra định danh Nhà cung cấp & Danh mục hàng hóa
- **Mã số thuế NCC:** `INV.seller.tax_code == PO.vendor_tax_code` (không khớp -> `VENDOR_TAX_CODE_MISMATCH`).
- **Hợp lệ sản phẩm:** Mọi `product_code` trên hóa đơn phải tồn tại trong `PO.po_lines` (không tồn tại -> `PRODUCT_NOT_ON_PO`).

### 2.2. Điều kiện Số lượng (Quantity Matching)
Tổng số lượng thực nhận được cộng dồn từ **tất cả** các phiếu nhập kho có trạng thái `state = 'DONE'`:

$$\text{GRN.total\_received\_qty}(p) = \sum_{\text{grn} \in \text{GRN}_{\text{DONE}}} \text{grn.received\_qty}(p)$$

$$\sum_{\text{line} \in \text{INV}} \text{line.quantity}(p) \le \text{GRN.total\_received\_qty}(p)$$

- Nếu số lượng xuất hóa đơn vượt quá số lượng đã thực nhập kho -> gắn cờ `QUANTITY_EXCEEDS_GRN` (chặn thanh toán hàng chưa nhập kho).

### 2.3. Điều kiện Đơn giá (Unit Price Tolerance)
Dung sai làm tròn tối đa cho phép là `0.5%` (`erp.price-tolerance-percent = 0.5`, tức $\tau = 0.005$):

$$\frac{\left|\text{INV.unit\_price} - \text{PO.unit\_price}\right|}{\text{PO.unit\_price}} \le 0.005$$

- Nếu vượt ngưỡng `0.5%` -> gắn cờ `PRICE_EXCEEDS_TOLERANCE`.

### 2.4. Quyết định trạng thái
- **`MATCHED` (`READY_TO_PAY`):** Khi danh sách sai lệch rỗng (`discrepancies.isEmpty()`). Hệ thống báo Odoo chuyển trạng thái hóa đơn mua hàng sang `READY_TO_PAY`.
- **`DISCREPANCY` (`PAYMENT_LOCKED`):** Khi có ít nhất 1 sai lệch. Hệ thống khóa thanh toán trên Odoo và gửi cảnh báo chi tiết qua `omnichannel-hub` tới Telegram Kế toán trưởng.

---

## 3. KIỂM TOÁN BẤT BIẾN SHA-256 HASH-CHAINING

Bảng `immutable_audit_logs` áp dụng **3 lớp bảo vệ chống giả mạo**:
1. **Tầng Repository:** `ImmutableAuditLogRepository` kế thừa `Repository<ImmutableAuditLog, Long>`, chỉ định nghĩa hàm đọc và `save`, không có hàm sửa/xóa.
2. **Tầng JPA Entity:** Annotation `@Immutable` cùng `@PreUpdate` và `@PreRemove` ném `UnsupportedOperationException`.
3. **Tầng Database (PostgreSQL Trigger):** File `data.sql` cài đặt trigger `trg_immutable_audit_logs_append_only` (`BEFORE UPDATE OR DELETE`) ném ngoại lệ SQL nếu có truy vấn sửa/xóa trực tiếp.

### Sơ đồ chuỗi băm SHA-256 (Hash-Chaining)

```mermaid
flowchart LR
    G["GENESIS_0000...0000"] --> B1
    subgraph B1["Audit Record #1"]
        P1["previous_hash = GENESIS"]
        D1["audit_code | entity | ref | action | canonical(snapshot_before/after) | timestamp_ms"]
        H1["current_hash = sha256(...)"]
    end
    H1 --> B2
    subgraph B2["Audit Record #2"]
        P2["previous_hash = Record#1.current_hash"]
        D2["audit_code | entity | ref | action | canonical(snapshot_before/after) | timestamp_ms"]
        H2["current_hash = sha256(...)"]
    end
    H2 --> B3["Audit Record #N ..."]
```

Endpoint `GET /api/v1/ap/audit-logs/verify-chain` duyệt tuần tự toàn bộ bản ghi theo `id ASC`, kiểm tra liên kết `previous_hash` và tính lại `SHA-256` từ dữ liệu JSONB chuẩn hóa để phát hiện ngay lập tức nếu có thao tác can thiệp dữ liệu trái phép.
