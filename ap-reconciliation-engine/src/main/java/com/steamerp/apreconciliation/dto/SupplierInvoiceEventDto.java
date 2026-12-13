package com.steamerp.apreconciliation.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

public class SupplierInvoiceEventDto {

    @JsonProperty("event_id")
    private String eventId;

    @JsonProperty("event_type")
    private String eventType;

    @JsonProperty("occurred_at")
    private String occurredAt;

    @JsonProperty("payload")
    private Payload payload;

    public SupplierInvoiceEventDto() {
    }

    public String getEventId() {
        return eventId;
    }

    public void setEventId(String eventId) {
        this.eventId = eventId;
    }

    public String getEventType() {
        return eventType;
    }

    public void setEventType(String eventType) {
        this.eventType = eventType;
    }

    public String getOccurredAt() {
        return occurredAt;
    }

    public void setOccurredAt(String occurredAt) {
        this.occurredAt = occurredAt;
    }

    public Payload getPayload() {
        return payload;
    }

    public void setPayload(Payload payload) {
        this.payload = payload;
    }

    public static class Payload {
        @JsonProperty("invoice_uuid")
        private String invoiceUuid;

        @JsonProperty("invoice_template")
        private String invoiceTemplate;

        @JsonProperty("invoice_number")
        private String invoiceNumber;

        @JsonProperty("invoice_date")
        private String invoiceDate;

        @JsonProperty("po_reference")
        private String poReference;

        @JsonProperty("seller")
        private Party seller;

        @JsonProperty("buyer")
        private Party buyer;

        @JsonProperty("signature_verification")
        private SignatureVerification signatureVerification;

        @JsonProperty("items")
        private List<InvoiceItem> items = new ArrayList<>();

        @JsonProperty("grand_total_before_tax")
        private BigDecimal grandTotalBeforeTax;

        @JsonProperty("grand_total_tax")
        private BigDecimal grandTotalTax;

        @JsonProperty("grand_total_amount")
        private BigDecimal grandTotalAmount;

        @JsonProperty("raw_xml_hash")
        private String rawXmlHash;

        public Payload() {
        }

        public String getInvoiceUuid() {
            return invoiceUuid;
        }

        public void setInvoiceUuid(String invoiceUuid) {
            this.invoiceUuid = invoiceUuid;
        }

        public String getInvoiceTemplate() {
            return invoiceTemplate;
        }

        public void setInvoiceTemplate(String invoiceTemplate) {
            this.invoiceTemplate = invoiceTemplate;
        }

        public String getInvoiceNumber() {
            return invoiceNumber;
        }

        public void setInvoiceNumber(String invoiceNumber) {
            this.invoiceNumber = invoiceNumber;
        }

        public String getInvoiceDate() {
            return invoiceDate;
        }

        public void setInvoiceDate(String invoiceDate) {
            this.invoiceDate = invoiceDate;
        }

        public String getPoReference() {
            return poReference;
        }

        public void setPoReference(String poReference) {
            this.poReference = poReference;
        }

        public Party getSeller() {
            return seller;
        }

        public void setSeller(Party seller) {
            this.seller = seller;
        }

        public Party getBuyer() {
            return buyer;
        }

        public void setBuyer(Party buyer) {
            this.buyer = buyer;
        }

        public SignatureVerification getSignatureVerification() {
            return signatureVerification;
        }

        public void setSignatureVerification(SignatureVerification signatureVerification) {
            this.signatureVerification = signatureVerification;
        }

        public List<InvoiceItem> getItems() {
            return items;
        }

        public void setItems(List<InvoiceItem> items) {
            this.items = items != null ? items : new ArrayList<>();
        }

        public BigDecimal getGrandTotalBeforeTax() {
            return grandTotalBeforeTax;
        }

        public void setGrandTotalBeforeTax(BigDecimal grandTotalBeforeTax) {
            this.grandTotalBeforeTax = grandTotalBeforeTax;
        }

        public BigDecimal getGrandTotalTax() {
            return grandTotalTax;
        }

        public void setGrandTotalTax(BigDecimal grandTotalTax) {
            this.grandTotalTax = grandTotalTax;
        }

        public BigDecimal getGrandTotalAmount() {
            return grandTotalAmount;
        }

        public void setGrandTotalAmount(BigDecimal grandTotalAmount) {
            this.grandTotalAmount = grandTotalAmount;
        }

        public String getRawXmlHash() {
            return rawXmlHash;
        }

        public void setRawXmlHash(String rawXmlHash) {
            this.rawXmlHash = rawXmlHash;
        }
    }

    public static class Party {
        @JsonProperty("tax_code")
        private String taxCode;

        @JsonProperty("company_name")
        private String companyName;

        public Party() {
        }

        public String getTaxCode() {
            return taxCode;
        }

        public void setTaxCode(String taxCode) {
            this.taxCode = taxCode;
        }

        public String getCompanyName() {
            return companyName;
        }

        public void setCompanyName(String companyName) {
            this.companyName = companyName;
        }
    }

    public static class SignatureVerification {
        @JsonProperty("is_valid")
        private boolean isValid;

        @JsonProperty("certificate_serial")
        private String certificateSerial;

        @JsonProperty("signed_timestamp")
        private String signedTimestamp;

        public SignatureVerification() {
        }

        public boolean isValid() {
            return isValid;
        }

        public void setValid(boolean valid) {
            isValid = valid;
        }

        public String getCertificateSerial() {
            return certificateSerial;
        }

        public void setCertificateSerial(String certificateSerial) {
            this.certificateSerial = certificateSerial;
        }

        public String getSignedTimestamp() {
            return signedTimestamp;
        }

        public void setSignedTimestamp(String signedTimestamp) {
            this.signedTimestamp = signedTimestamp;
        }
    }

    public static class InvoiceItem {
        @JsonProperty("line_no")
        private int lineNo;

        @JsonProperty("product_code")
        private String productCode;

        @JsonProperty("product_name")
        private String productName;

        @JsonProperty("quantity")
        private BigDecimal quantity;

        @JsonProperty("unit_price")
        private BigDecimal unitPrice;

        @JsonProperty("vat_rate")
        private BigDecimal vatRate;

        @JsonProperty("amount_before_tax")
        private BigDecimal amountBeforeTax;

        @JsonProperty("tax_amount")
        private BigDecimal taxAmount;

        @JsonProperty("total_amount")
        private BigDecimal totalAmount;

        public InvoiceItem() {
        }

        public int getLineNo() {
            return lineNo;
        }

        public void setLineNo(int lineNo) {
            this.lineNo = lineNo;
        }

        public String getProductCode() {
            return productCode;
        }

        public void setProductCode(String productCode) {
            this.productCode = productCode;
        }

        public String getProductName() {
            return productName;
        }

        public void setProductName(String productName) {
            this.productName = productName;
        }

        public BigDecimal getQuantity() {
            return quantity;
        }

        public void setQuantity(BigDecimal quantity) {
            this.quantity = quantity;
        }

        public BigDecimal getUnitPrice() {
            return unitPrice;
        }

        public void setUnitPrice(BigDecimal unitPrice) {
            this.unitPrice = unitPrice;
        }

        public BigDecimal getVatRate() {
            return vatRate;
        }

        public void setVatRate(BigDecimal vatRate) {
            this.vatRate = vatRate;
        }

        public BigDecimal getAmountBeforeTax() {
            return amountBeforeTax;
        }

        public void setAmountBeforeTax(BigDecimal amountBeforeTax) {
            this.amountBeforeTax = amountBeforeTax;
        }

        public BigDecimal getTaxAmount() {
            return taxAmount;
        }

        public void setTaxAmount(BigDecimal taxAmount) {
            this.taxAmount = taxAmount;
        }

        public BigDecimal getTotalAmount() {
            return totalAmount;
        }

        public void setTotalAmount(BigDecimal totalAmount) {
            this.totalAmount = totalAmount;
        }
    }
}
