package com.steamerp.apreconciliation.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "supplier_invoices")
public class SupplierInvoice {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "invoice_uuid", nullable = false, unique = true, length = 100)
    private String invoiceUuid;

    @Column(name = "invoice_template", length = 50)
    private String invoiceTemplate;

    @Column(name = "invoice_number", nullable = false, length = 50)
    private String invoiceNumber;

    @Column(name = "vendor_tax_code", nullable = false, length = 50)
    private String vendorTaxCode;

    @Column(name = "po_reference", nullable = false, length = 50)
    private String poReference;

    @Column(name = "grand_total_amount", nullable = false, precision = 18, scale = 2)
    private BigDecimal grandTotalAmount;

    @Column(name = "raw_xml_hash", nullable = false, length = 128)
    private String rawXmlHash;

    @Column(name = "received_at", nullable = false)
    private Instant receivedAt;

    public SupplierInvoice() {
    }

    public UUID getId() {
        return id;
    }

    public void setId(UUID id) {
        this.id = id;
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

    public String getVendorTaxCode() {
        return vendorTaxCode;
    }

    public void setVendorTaxCode(String vendorTaxCode) {
        this.vendorTaxCode = vendorTaxCode;
    }

    public String getPoReference() {
        return poReference;
    }

    public void setPoReference(String poReference) {
        this.poReference = poReference;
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

    public Instant getReceivedAt() {
        return receivedAt;
    }

    public void setReceivedAt(Instant receivedAt) {
        this.receivedAt = receivedAt;
    }
}
