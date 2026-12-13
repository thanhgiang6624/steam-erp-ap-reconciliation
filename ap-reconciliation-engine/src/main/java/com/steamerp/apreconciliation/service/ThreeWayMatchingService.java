package com.steamerp.apreconciliation.service;

import com.steamerp.apreconciliation.dto.DiscrepancyDetailDto;
import com.steamerp.apreconciliation.dto.OdooPoGrnSummaryDto;
import com.steamerp.apreconciliation.dto.SupplierInvoiceEventDto;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Executes BR-04 3-Way Matching across PO, GRN (DONE), and Supplier Invoice.
 */
@Service
public class ThreeWayMatchingService {

    private static final BigDecimal ONE_HUNDRED = new BigDecimal("100");
    private final BigDecimal maxPriceToleranceRatio;

    public ThreeWayMatchingService(
            @Value("${erp.price-tolerance-percent:0.5}") BigDecimal priceTolerancePercent) {
        this.maxPriceToleranceRatio = priceTolerancePercent.divide(ONE_HUNDRED, 10, RoundingMode.HALF_UP);
    }

    public MatchingOutcome reconcile(
            SupplierInvoiceEventDto.Payload invoice,
            OdooPoGrnSummaryDto poSummary) {

        List<DiscrepancyDetailDto> discrepancies = new ArrayList<>();

        String invVendorTax = safeTrim(invoice.getSeller() != null ? invoice.getSeller().getTaxCode() : null);
        String poVendorTax = safeTrim(poSummary.getVendorTaxCode());
        if (!invVendorTax.equalsIgnoreCase(poVendorTax)) {
            DiscrepancyDetailDto d = new DiscrepancyDetailDto();
            d.setProductCode("HEADER");
            d.setReason("VENDOR_TAX_CODE_MISMATCH");
            d.setDetail("Invoice seller tax_code '" + invVendorTax
                    + "' does not match PO vendor_tax_code '" + poVendorTax + "'");
            discrepancies.add(d);
        }

        Map<String, OdooPoGrnSummaryDto.PoLine> poLineByProduct = new LinkedHashMap<>();
        for (OdooPoGrnSummaryDto.PoLine line : poSummary.getPoLines()) {
            if (line.getProductCode() != null) {
                poLineByProduct.put(line.getProductCode().trim(), line);
            }
        }

        // Aggregate total received quantity across all DONE GRN documents
        Map<String, BigDecimal> grnReceivedByProduct = new LinkedHashMap<>();
        List<String> doneGrnNumbers = new ArrayList<>();
        for (OdooPoGrnSummaryDto.GrnDocument grn : poSummary.getGrnDocuments()) {
            if ("DONE".equalsIgnoreCase(safeTrim(grn.getState()))) {
                if (grn.getGrnNumber() != null && !grn.getGrnNumber().isBlank()) {
                    doneGrnNumbers.add(grn.getGrnNumber().trim());
                }
                for (OdooPoGrnSummaryDto.GrnLine grnLine : grn.getReceivedLines()) {
                    String code = safeTrim(grnLine.getProductCode());
                    BigDecimal qty = nonNull(grnLine.getReceivedQty());
                    grnReceivedByProduct.merge(code, qty, BigDecimal::add);
                }
            }
        }

        // Track cumulative invoiced quantity per product in case invoice splits lines
        Map<String, BigDecimal> cumulativeInvQtyByProduct = new LinkedHashMap<>();

        if (invoice.getItems() == null || invoice.getItems().isEmpty()) {
            DiscrepancyDetailDto d = new DiscrepancyDetailDto();
            d.setProductCode("HEADER");
            d.setReason("EMPTY_INVOICE_ITEMS");
            d.setDetail("Supplier invoice contains zero line items");
            discrepancies.add(d);
        } else {
            for (SupplierInvoiceEventDto.InvoiceItem item : invoice.getItems()) {
                String productCode = safeTrim(item.getProductCode());
                BigDecimal lineInvQty = nonNull(item.getQuantity());
                BigDecimal invUnitPrice = nonNull(item.getUnitPrice());
                BigDecimal cumulativeInvQty = cumulativeInvQtyByProduct.merge(
                        productCode, lineInvQty, BigDecimal::add);

                OdooPoGrnSummaryDto.PoLine poLine = poLineByProduct.get(productCode);
                if (poLine == null) {
                    DiscrepancyDetailDto d = new DiscrepancyDetailDto();
                    d.setProductCode(productCode);
                    d.setReason("PRODUCT_NOT_ON_PO");
                    d.setInvQty(lineInvQty);
                    d.setInvUnitPrice(invUnitPrice);
                    d.setDetail("Product '" + productCode + "' does not exist on PO " + poSummary.getPoNumber());
                    discrepancies.add(d);
                    continue;
                }

                BigDecimal poQty = nonNull(poLine.getOrderedQty());
                BigDecimal poUnitPrice = nonNull(poLine.getPoUnitPrice());
                BigDecimal grnQty = grnReceivedByProduct.getOrDefault(productCode, BigDecimal.ZERO);

                // BR-04 Quantity Rule: INV.qty <= GRN.total_received_qty
                if (cumulativeInvQty.compareTo(grnQty) > 0) {
                    DiscrepancyDetailDto d = new DiscrepancyDetailDto();
                    d.setProductCode(productCode);
                    d.setReason("QUANTITY_EXCEEDS_GRN");
                    d.setPoQty(poQty);
                    d.setGrnQty(grnQty);
                    d.setInvQty(cumulativeInvQty);
                    d.setPoUnitPrice(poUnitPrice);
                    d.setInvUnitPrice(invUnitPrice);
                    d.setDetail("Invoiced quantity (" + cumulativeInvQty.stripTrailingZeros().toPlainString()
                            + ") exceeds DONE GRN received quantity ("
                            + grnQty.stripTrailingZeros().toPlainString() + ")");
                    discrepancies.add(d);
                }

                // BR-04 Unit Price Rule: |INV.unit_price - PO.unit_price| / PO.unit_price <= 0.5%
                boolean priceViolation = false;
                if (poUnitPrice.compareTo(BigDecimal.ZERO) <= 0) {
                    priceViolation = invUnitPrice.compareTo(poUnitPrice) != 0;
                } else {
                    BigDecimal diff = invUnitPrice.subtract(poUnitPrice).abs();
                    BigDecimal varianceRatio = diff.divide(poUnitPrice, 10, RoundingMode.HALF_UP);
                    priceViolation = varianceRatio.compareTo(maxPriceToleranceRatio) > 0;
                }

                if (priceViolation) {
                    DiscrepancyDetailDto d = new DiscrepancyDetailDto();
                    d.setProductCode(productCode);
                    d.setReason("PRICE_EXCEEDS_TOLERANCE");
                    d.setPoQty(poQty);
                    d.setGrnQty(grnQty);
                    d.setInvQty(lineInvQty);
                    d.setPoUnitPrice(poUnitPrice);
                    d.setInvUnitPrice(invUnitPrice);
                    d.setDetail("Invoice unit price (" + invUnitPrice.stripTrailingZeros().toPlainString()
                            + ") differs from PO unit price (" + poUnitPrice.stripTrailingZeros().toPlainString()
                            + ") beyond 0.5% tolerance");
                    discrepancies.add(d);
                }
            }
        }

        boolean matched = discrepancies.isEmpty();
        String matchStatus = matched ? "MATCHED" : "DISCREPANCY";
        String paymentAuth = matched ? "READY_TO_PAY" : "PAYMENT_LOCKED";
        String combinedGrnNumbers = doneGrnNumbers.stream().distinct().collect(Collectors.joining(","));

        return new MatchingOutcome(matchStatus, paymentAuth, combinedGrnNumbers, discrepancies);
    }

    private static String safeTrim(String value) {
        return value == null ? "" : value.trim();
    }

    private static BigDecimal nonNull(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    public static class MatchingOutcome {
        private final String matchStatus;
        private final String paymentAuthorization;
        private final String grnNumbers;
        private final List<DiscrepancyDetailDto> discrepancies;

        public MatchingOutcome(
                String matchStatus,
                String paymentAuthorization,
                String grnNumbers,
                List<DiscrepancyDetailDto> discrepancies) {
            this.matchStatus = matchStatus;
            this.paymentAuthorization = paymentAuthorization;
            this.grnNumbers = grnNumbers;
            this.discrepancies = discrepancies;
        }

        public String getMatchStatus() {
            return matchStatus;
        }

        public String getPaymentAuthorization() {
            return paymentAuthorization;
        }

        public String getGrnNumbers() {
            return grnNumbers;
        }

        public List<DiscrepancyDetailDto> getDiscrepancies() {
            return discrepancies;
        }
    }
}
