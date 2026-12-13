package com.steamerp.apreconciliation.entity;

import com.steamerp.apreconciliation.dto.DiscrepancyDetailDto;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Entity
@Table(name = "reconciliation_results")
public class ReconciliationResult {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "reconciliation_code", nullable = false, unique = true, length = 64)
    private String reconciliationCode;

    @OneToOne(fetch = FetchType.EAGER, optional = false)
    @JoinColumn(name = "supplier_invoice_id", nullable = false, unique = true)
    private SupplierInvoice supplierInvoice;

    @Column(name = "po_number", nullable = false, length = 50)
    private String poNumber;

    @Column(name = "grn_number", length = 255)
    private String grnNumber;

    @Column(name = "match_status", nullable = false, length = 30)
    private String matchStatus;

    @Column(name = "payment_authorization", nullable = false, length = 30)
    private String paymentAuthorization;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "discrepancy_details", columnDefinition = "jsonb")
    private List<DiscrepancyDetailDto> discrepancyDetails = new ArrayList<>();

    @Column(name = "reconciled_at", nullable = false)
    private Instant reconciledAt;

    public ReconciliationResult() {
    }

    public UUID getId() {
        return id;
    }

    public void setId(UUID id) {
        this.id = id;
    }

    public String getReconciliationCode() {
        return reconciliationCode;
    }

    public void setReconciliationCode(String reconciliationCode) {
        this.reconciliationCode = reconciliationCode;
    }

    public SupplierInvoice getSupplierInvoice() {
        return supplierInvoice;
    }

    public void setSupplierInvoice(SupplierInvoice supplierInvoice) {
        this.supplierInvoice = supplierInvoice;
    }

    public String getPoNumber() {
        return poNumber;
    }

    public void setPoNumber(String poNumber) {
        this.poNumber = poNumber;
    }

    public String getGrnNumber() {
        return grnNumber;
    }

    public void setGrnNumber(String grnNumber) {
        this.grnNumber = grnNumber;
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

    public List<DiscrepancyDetailDto> getDiscrepancyDetails() {
        return discrepancyDetails;
    }

    public void setDiscrepancyDetails(List<DiscrepancyDetailDto> discrepancyDetails) {
        this.discrepancyDetails = discrepancyDetails != null ? discrepancyDetails : new ArrayList<>();
    }

    public Instant getReconciledAt() {
        return reconciledAt;
    }

    public void setReconciledAt(Instant reconciledAt) {
        this.reconciledAt = reconciledAt;
    }
}
