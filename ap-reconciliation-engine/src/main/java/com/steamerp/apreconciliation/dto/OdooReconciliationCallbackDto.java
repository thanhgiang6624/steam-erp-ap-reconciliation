package com.steamerp.apreconciliation.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.ArrayList;
import java.util.List;

public class OdooReconciliationCallbackDto {

    @JsonProperty("reconciliation_id")
    private String reconciliationId;

    @JsonProperty("po_number")
    private String poNumber;

    @JsonProperty("supplier_invoice_number")
    private String supplierInvoiceNumber;

    @JsonProperty("match_status")
    private String matchStatus;

    @JsonProperty("payment_authorization")
    private String paymentAuthorization;

    @JsonProperty("discrepancies")
    private List<DiscrepancyDetailDto> discrepancies = new ArrayList<>();

    @JsonProperty("audit_hash")
    private String auditHash;

    public OdooReconciliationCallbackDto() {
    }

    public String getReconciliationId() {
        return reconciliationId;
    }

    public void setReconciliationId(String reconciliationId) {
        this.reconciliationId = reconciliationId;
    }

    public String getPoNumber() {
        return poNumber;
    }

    public void setPoNumber(String poNumber) {
        this.poNumber = poNumber;
    }

    public String getSupplierInvoiceNumber() {
        return supplierInvoiceNumber;
    }

    public void setSupplierInvoiceNumber(String supplierInvoiceNumber) {
        this.supplierInvoiceNumber = supplierInvoiceNumber;
    }

    public String getMatchStatus() {
        return matchStatus;
    }

    public void setMatchStatus(String matchStatus) {
        this.matchStatus = matchStatus;
    }

    public String getPaymentAuthorization() {
        return paymentAuthorization;
    }

    public void setPaymentAuthorization(String paymentAuthorization) {
        this.paymentAuthorization = paymentAuthorization;
    }

    public List<DiscrepancyDetailDto> getDiscrepancies() {
        return discrepancies;
    }

    public void setDiscrepancies(List<DiscrepancyDetailDto> discrepancies) {
        this.discrepancies = discrepancies != null ? discrepancies : new ArrayList<>();
    }

    public String getAuditHash() {
        return auditHash;
    }

    public void setAuditHash(String auditHash) {
        this.auditHash = auditHash;
    }
}
