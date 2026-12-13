package com.steamerp.apreconciliation.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

public class OdooPoGrnSummaryDto {

    @JsonProperty("po_number")
    private String poNumber;

    @JsonProperty("vendor_tax_code")
    private String vendorTaxCode;

    @JsonProperty("vendor_name")
    private String vendorName;

    @JsonProperty("po_status")
    private String poStatus;

    @JsonProperty("po_lines")
    private List<PoLine> poLines = new ArrayList<>();

    @JsonProperty("grn_documents")
    private List<GrnDocument> grnDocuments = new ArrayList<>();

    public OdooPoGrnSummaryDto() {
    }

    public String getPoNumber() {
        return poNumber;
    }

    public void setPoNumber(String poNumber) {
        this.poNumber = poNumber;
    }

    public String getVendorTaxCode() {
        return vendorTaxCode;
    }

    public void setVendorTaxCode(String vendorTaxCode) {
        this.vendorTaxCode = vendorTaxCode;
    }

    public String getVendorName() {
        return vendorName;
    }

    public void setVendorName(String vendorName) {
        this.vendorName = vendorName;
    }

    public String getPoStatus() {
        return poStatus;
    }

    public void setPoStatus(String poStatus) {
        this.poStatus = poStatus;
    }

    public List<PoLine> getPoLines() {
        return poLines;
    }

    public void setPoLines(List<PoLine> poLines) {
        this.poLines = poLines != null ? poLines : new ArrayList<>();
    }

    public List<GrnDocument> getGrnDocuments() {
        return grnDocuments;
    }

    public void setGrnDocuments(List<GrnDocument> grnDocuments) {
        this.grnDocuments = grnDocuments != null ? grnDocuments : new ArrayList<>();
    }

    public static class PoLine {
        @JsonProperty("product_code")
        private String productCode;

        @JsonProperty("product_name")
        private String productName;

        @JsonProperty("ordered_qty")
        private BigDecimal orderedQty;

        @JsonProperty("po_unit_price")
        private BigDecimal poUnitPrice;

        @JsonProperty("vat_rate")
        private BigDecimal vatRate;

        public PoLine() {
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

        public BigDecimal getOrderedQty() {
            return orderedQty;
        }

        public void setOrderedQty(BigDecimal orderedQty) {
            this.orderedQty = orderedQty;
        }

        public BigDecimal getPoUnitPrice() {
            return poUnitPrice;
        }

        public void setPoUnitPrice(BigDecimal poUnitPrice) {
            this.poUnitPrice = poUnitPrice;
        }

        public BigDecimal getVatRate() {
            return vatRate;
        }

        public void setVatRate(BigDecimal vatRate) {
            this.vatRate = vatRate;
        }
    }

    public static class GrnDocument {
        @JsonProperty("grn_number")
        private String grnNumber;

        @JsonProperty("received_date")
        private String receivedDate;

        @JsonProperty("state")
        private String state;

        @JsonProperty("received_lines")
        private List<GrnLine> receivedLines = new ArrayList<>();

        public GrnDocument() {
        }

        public String getGrnNumber() {
            return grnNumber;
        }

        public void setGrnNumber(String grnNumber) {
            this.grnNumber = grnNumber;
        }

        public String getReceivedDate() {
            return receivedDate;
        }

        public void setReceivedDate(String receivedDate) {
            this.receivedDate = receivedDate;
        }

        public String getState() {
            return state;
        }

        public void setState(String state) {
            this.state = state;
        }

        public List<GrnLine> getReceivedLines() {
            return receivedLines;
        }

        public void setReceivedLines(List<GrnLine> receivedLines) {
            this.receivedLines = receivedLines != null ? receivedLines : new ArrayList<>();
        }
    }

    public static class GrnLine {
        @JsonProperty("product_code")
        private String productCode;

        @JsonProperty("received_qty")
        private BigDecimal receivedQty;

        public GrnLine() {
        }

        public String getProductCode() {
            return productCode;
        }

        public void setProductCode(String productCode) {
            this.productCode = productCode;
        }

        public BigDecimal getReceivedQty() {
            return receivedQty;
        }

        public void setReceivedQty(BigDecimal receivedQty) {
            this.receivedQty = receivedQty;
        }
    }
}
