package com.steamerp.apreconciliation.service;

import com.steamerp.apreconciliation.dto.OdooPoGrnSummaryDto;
import com.steamerp.apreconciliation.dto.SupplierInvoiceEventDto;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ThreeWayMatchingServiceTest {

    private ThreeWayMatchingService matchingService;

    @BeforeEach
    void setUp() {
        matchingService = new ThreeWayMatchingService(new BigDecimal("0.5"));
    }

    private static OdooPoGrnSummaryDto buildPoSummary(
            String taxCode,
            BigDecimal orderedQty,
            BigDecimal poPrice,
            List<OdooPoGrnSummaryDto.GrnDocument> grns) {
        OdooPoGrnSummaryDto.PoLine poLine = new OdooPoGrnSummaryDto.PoLine();
        poLine.setProductCode("KIT-SPIKE-PRIME");
        poLine.setProductName("Bộ Lego Education Spike Prime");
        poLine.setOrderedQty(orderedQty);
        poLine.setPoUnitPrice(poPrice);
        poLine.setVatRate(new BigDecimal("8"));

        OdooPoGrnSummaryDto summary = new OdooPoGrnSummaryDto();
        summary.setPoNumber("PO-2026-0031");
        summary.setVendorTaxCode(taxCode);
        summary.setVendorName("Công ty Thiết bị Việt");
        summary.setPoStatus("PURCHASE_CONFIRMED");
        summary.setPoLines(List.of(poLine));
        summary.setGrnDocuments(grns);
        return summary;
    }

    private static OdooPoGrnSummaryDto.GrnDocument buildGrn(String number, String state, BigDecimal qty) {
        OdooPoGrnSummaryDto.GrnLine line = new OdooPoGrnSummaryDto.GrnLine();
        line.setProductCode("KIT-SPIKE-PRIME");
        line.setReceivedQty(qty);

        OdooPoGrnSummaryDto.GrnDocument grn = new OdooPoGrnSummaryDto.GrnDocument();
        grn.setGrnNumber(number);
        grn.setState(state);
        grn.setReceivedLines(List.of(line));
        return grn;
    }

    private static SupplierInvoiceEventDto.Payload buildInvoice(
            String taxCode,
            String productCode,
            BigDecimal qty,
            BigDecimal price) {
        SupplierInvoiceEventDto.Party seller = new SupplierInvoiceEventDto.Party();
        seller.setTaxCode(taxCode);
        seller.setCompanyName("Công ty Thiết bị Việt");

        SupplierInvoiceEventDto.InvoiceItem item = new SupplierInvoiceEventDto.InvoiceItem();
        item.setLineNo(1);
        item.setProductCode(productCode);
        item.setQuantity(qty);
        item.setUnitPrice(price);

        SupplierInvoiceEventDto.Payload payload = new SupplierInvoiceEventDto.Payload();
        payload.setInvoiceUuid("INV-TEST-01");
        payload.setInvoiceNumber("0000842");
        payload.setPoReference("PO-2026-0031");
        payload.setSeller(seller);
        payload.setItems(List.of(item));
        return payload;
    }

    @Test
    void tc032_exactMatchReturnsReadyToPay() {
        var po = buildPoSummary("0108889999", new BigDecimal("10"), new BigDecimal("11500000"),
                List.of(buildGrn("WH/IN/00045", "DONE", new BigDecimal("10"))));
        var inv = buildInvoice("0108889999", "KIT-SPIKE-PRIME", new BigDecimal("10"), new BigDecimal("11500000"));

        var outcome = matchingService.reconcile(inv, po);
        assertEquals("MATCHED", outcome.getMatchStatus());
        assertEquals("READY_TO_PAY", outcome.getPaymentAuthorization());
        assertTrue(outcome.getDiscrepancies().isEmpty());
    }

    @Test
    void tc033_priceAtExactToleranceBoundaryMatches() {
        var po = buildPoSummary("0108889999", new BigDecimal("10"), new BigDecimal("10000000"),
                List.of(buildGrn("WH/IN/00045", "DONE", new BigDecimal("10"))));

        var plusHalfPercent = buildInvoice("0108889999", "KIT-SPIKE-PRIME", new BigDecimal("10"), new BigDecimal("10050000"));
        assertEquals("MATCHED", matchingService.reconcile(plusHalfPercent, po).getMatchStatus());

        var minusHalfPercent = buildInvoice("0108889999", "KIT-SPIKE-PRIME", new BigDecimal("10"), new BigDecimal("9950000"));
        assertEquals("MATCHED", matchingService.reconcile(minusHalfPercent, po).getMatchStatus());
    }

    @Test
    void tc034_priceAboveToleranceFlagsDiscrepancy() {
        var po = buildPoSummary("0108889999", new BigDecimal("10"), new BigDecimal("10000000"),
                List.of(buildGrn("WH/IN/00045", "DONE", new BigDecimal("10"))));

        var overUpper = buildInvoice("0108889999", "KIT-SPIKE-PRIME", new BigDecimal("10"), new BigDecimal("10051000"));
        var out1 = matchingService.reconcile(overUpper, po);
        assertEquals("DISCREPANCY", out1.getMatchStatus());
        assertEquals("PAYMENT_LOCKED", out1.getPaymentAuthorization());
        assertEquals("PRICE_EXCEEDS_TOLERANCE", out1.getDiscrepancies().get(0).getReason());

        var underLower = buildInvoice("0108889999", "KIT-SPIKE-PRIME", new BigDecimal("10"), new BigDecimal("9949000"));
        var out2 = matchingService.reconcile(underLower, po);
        assertEquals("DISCREPANCY", out2.getMatchStatus());
        assertEquals("PRICE_EXCEEDS_TOLERANCE", out2.getDiscrepancies().get(0).getReason());
    }

    @Test
    void tc035_aggregatesDoneGrnsAndIgnoresNonDoneGrns() {
        var poMatched = buildPoSummary("0108889999", new BigDecimal("10"), new BigDecimal("11500000"),
                List.of(
                        buildGrn("WH/IN/00045-A", "DONE", new BigDecimal("5")),
                        buildGrn("WH/IN/00045-B", "DONE", new BigDecimal("5")),
                        buildGrn("WH/IN/00045-C", "ASSIGNED", new BigDecimal("4"))));
        var inv = buildInvoice("0108889999", "KIT-SPIKE-PRIME", new BigDecimal("10"), new BigDecimal("11500000"));
        assertEquals("MATCHED", matchingService.reconcile(inv, poMatched).getMatchStatus());

        var poShort = buildPoSummary("0108889999", new BigDecimal("10"), new BigDecimal("11500000"),
                List.of(
                        buildGrn("WH/IN/00045-A", "DONE", new BigDecimal("5")),
                        buildGrn("WH/IN/00045-C", "ASSIGNED", new BigDecimal("5"))));
        var out = matchingService.reconcile(inv, poShort);
        assertEquals("DISCREPANCY", out.getMatchStatus());
        assertEquals("QUANTITY_EXCEEDS_GRN", out.getDiscrepancies().get(0).getReason());
    }

    @Test
    void tc036_tc037_partialGrnTaxMismatchAndUnknownProductFlagDiscrepancy() {
        var poPartial = buildPoSummary("0108889999", new BigDecimal("10"), new BigDecimal("11500000"),
                List.of(buildGrn("WH/IN/00046", "DONE", new BigDecimal("8"))));
        var inv = buildInvoice("0108889999", "KIT-SPIKE-PRIME", new BigDecimal("10"), new BigDecimal("11500000"));
        var outPartial = matchingService.reconcile(inv, poPartial);
        assertEquals("DISCREPANCY", outPartial.getMatchStatus());
        assertEquals("QUANTITY_EXCEEDS_GRN", outPartial.getDiscrepancies().get(0).getReason());

        var badTaxInv = buildInvoice("0109999999", "UNKNOWN-ITEM", new BigDecimal("1"), new BigDecimal("100"));
        var outBad = matchingService.reconcile(badTaxInv, poPartial);
        assertEquals("DISCREPANCY", outBad.getMatchStatus());
        assertEquals(2, outBad.getDiscrepancies().size());
        assertEquals("VENDOR_TAX_CODE_MISMATCH", outBad.getDiscrepancies().get(0).getReason());
        assertEquals("PRODUCT_NOT_ON_PO", outBad.getDiscrepancies().get(1).getReason());
    }
}
