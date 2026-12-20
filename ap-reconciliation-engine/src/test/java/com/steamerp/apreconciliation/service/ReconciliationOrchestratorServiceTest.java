package com.steamerp.apreconciliation.service;

import com.steamerp.apreconciliation.dto.OdooPoGrnSummaryDto;
import com.steamerp.apreconciliation.dto.SupplierInvoiceEventDto;
import com.steamerp.apreconciliation.entity.ImmutableAuditLog;
import com.steamerp.apreconciliation.entity.ReconciliationResult;
import com.steamerp.apreconciliation.entity.SupplierInvoice;
import com.steamerp.apreconciliation.repository.ReconciliationResultRepository;
import com.steamerp.apreconciliation.repository.SupplierInvoiceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReconciliationOrchestratorServiceTest {

    private SupplierInvoiceRepository invoiceRepo;
    private ReconciliationResultRepository resultRepo;
    private OdooIntegrationClient odooClient;
    private OmnichannelNotificationClient notificationClient;
    private ImmutableAuditLogService auditLogService;
    private ReconciliationOrchestratorService orchestrator;

    @BeforeEach
    void setUp() {
        invoiceRepo = mock(SupplierInvoiceRepository.class);
        resultRepo = mock(ReconciliationResultRepository.class);
        odooClient = mock(OdooIntegrationClient.class);
        notificationClient = mock(OmnichannelNotificationClient.class);
        auditLogService = mock(ImmutableAuditLogService.class);

        when(invoiceRepo.save(any(SupplierInvoice.class))).thenAnswer(inv -> inv.getArgument(0));
        when(resultRepo.save(any(ReconciliationResult.class))).thenAnswer(inv -> inv.getArgument(0));
        ImmutableAuditLog log = new ImmutableAuditLog();
        log.setCurrentHash("sha256:abc123");
        when(auditLogService.recordAuditLog(anyString(), anyString(), anyString(), any(), any())).thenReturn(log);

        orchestrator = new ReconciliationOrchestratorService(
                invoiceRepo,
                resultRepo,
                odooClient,
                notificationClient,
                new ThreeWayMatchingService(new BigDecimal("0.5")),
                auditLogService);
    }

    private static SupplierInvoiceEventDto sampleEvent(String uuid, BigDecimal qty) {
        var seller = new SupplierInvoiceEventDto.Party();
        seller.setTaxCode("0108889999");

        var item = new SupplierInvoiceEventDto.InvoiceItem();
        item.setProductCode("KIT-SPIKE-PRIME");
        item.setQuantity(qty);
        item.setUnitPrice(new BigDecimal("11500000"));

        var payload = new SupplierInvoiceEventDto.Payload();
        payload.setInvoiceUuid(uuid);
        payload.setInvoiceNumber("0000842");
        payload.setPoReference("PO-2026-0032");
        payload.setSeller(seller);
        payload.setItems(List.of(item));
        payload.setGrandTotalAmount(new BigDecimal("124200000"));
        payload.setRawXmlHash("sha256:0001");

        var event = new SupplierInvoiceEventDto();
        event.setPayload(payload);
        return event;
    }

    private static OdooPoGrnSummaryDto samplePo(BigDecimal grnQty) {
        var poLine = new OdooPoGrnSummaryDto.PoLine();
        poLine.setProductCode("KIT-SPIKE-PRIME");
        poLine.setOrderedQty(new BigDecimal("10"));
        poLine.setPoUnitPrice(new BigDecimal("11500000"));

        var grnLine = new OdooPoGrnSummaryDto.GrnLine();
        grnLine.setProductCode("KIT-SPIKE-PRIME");
        grnLine.setReceivedQty(grnQty);

        var grn = new OdooPoGrnSummaryDto.GrnDocument();
        grn.setGrnNumber("WH/IN/00046");
        grn.setState("DONE");
        grn.setReceivedLines(List.of(grnLine));

        var po = new OdooPoGrnSummaryDto();
        po.setPoNumber("PO-2026-0032");
        po.setVendorTaxCode("0108889999");
        po.setPoStatus("PURCHASE_CONFIRMED");
        po.setPoLines(List.of(poLine));
        po.setGrnDocuments(List.of(grn));
        return po;
    }

    @Test
    void tc038_skipsDuplicateInvoiceUuidAndAlertsOnDiscrepancy() {
        when(invoiceRepo.findByInvoiceUuid("INV-DUP-01")).thenReturn(Optional.of(new SupplierInvoice()));
        orchestrator.processSupplierInvoice(sampleEvent("INV-DUP-01", new BigDecimal("10")));
        verify(odooClient, never()).getPoGrnSummary(anyString());

        when(invoiceRepo.findByInvoiceUuid("INV-DISC-01")).thenReturn(Optional.empty());
        when(odooClient.getPoGrnSummary("PO-2026-0032")).thenReturn(samplePo(new BigDecimal("8")));

        orchestrator.processSupplierInvoice(sampleEvent("INV-DISC-01", new BigDecimal("10")));

        verify(odooClient).sendReconciliationCallback(argThat(cb ->
                "DISCREPANCY".equals(cb.getMatchStatus())
                        && "PAYMENT_LOCKED".equals(cb.getPaymentAuthorization())));
        verify(notificationClient).sendDiscrepancyAlert(anyString(), anyString(), anyString(), anyList());
    }
}
