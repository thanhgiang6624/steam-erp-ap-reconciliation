package com.steamerp.apreconciliation.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.math.BigDecimal;

public class DiscrepancyDetailDto {

    @JsonProperty("product_code")
    private String productCode;

    @JsonProperty("reason")
    private String reason;

    @JsonProperty("po_qty")
    private BigDecimal poQty;

    @JsonProperty("grn_qty")
    private BigDecimal grnQty;

    @JsonProperty("inv_qty")
    private BigDecimal invQty;

    @JsonProperty("po_unit_price")
    private BigDecimal poUnitPrice;

    @JsonProperty("inv_unit_price")
    private BigDecimal invUnitPrice;

    @JsonProperty("detail")
    private String detail;

    public DiscrepancyDetailDto() {
    }

    public String getProductCode() {
        return productCode;
    }

    public void setProductCode(String productCode) {
        this.productCode = productCode;
    }

    public String getReason() {
        return reason;
    }

    public void setReason(String reason) {
        this.reason = reason;
    }

    public BigDecimal getPoQty() {
        return poQty;
    }

    public void setPoQty(BigDecimal poQty) {
        this.poQty = poQty;
    }

    public BigDecimal getGrnQty() {
        return grnQty;
    }

    public void setGrnQty(BigDecimal grnQty) {
        this.grnQty = grnQty;
    }

    public BigDecimal getInvQty() {
        return invQty;
    }

    public void setInvQty(BigDecimal invQty) {
        this.invQty = invQty;
    }

    public BigDecimal getPoUnitPrice() {
        return poUnitPrice;
    }

    public void setPoUnitPrice(BigDecimal poUnitPrice) {
        this.poUnitPrice = poUnitPrice;
    }

    public BigDecimal getInvUnitPrice() {
        return invUnitPrice;
    }

    public void setInvUnitPrice(BigDecimal invUnitPrice) {
        this.invUnitPrice = invUnitPrice;
    }

    public String getDetail() {
        return detail;
    }

    public void setDetail(String detail) {
        this.detail = detail;
    }
}
