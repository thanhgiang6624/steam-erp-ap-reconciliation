package com.steamerp.apreconciliation.service;

import com.steamerp.apreconciliation.dto.OdooPoGrnSummaryDto;
import com.steamerp.apreconciliation.dto.OdooReconciliationCallbackDto;
import com.steamerp.apreconciliation.dto.SupplierInvoiceEventDto;
import com.steamerp.apreconciliation.entity.ImmutableAuditLog;
import com.steamerp.apreconciliation.entity.ReconciliationResult;
import com.steamerp.apreconciliation.entity.SupplierInvoice;
import com.steamerp.apreconciliation.repository.ReconciliationResultRepository;
import com.steamerp.apreconciliation.repository.SupplierInvoiceRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Orchestrates idempotent persistence, BR-04 3-way matching, immutable audit logging,
 * Odoo AP callback, and Omnichannel discrepancy alerts.
 */
@Service
public class ReconciliationOrchestratorService {

    private static final Logger log = LoggerFactory.getLogger(ReconciliationOrchestratorService.class);
    private static final DateTimeFormatter DATE_PART_FMT =
            DateTimeFormatter.ofPattern("yyyyMMdd").withZone(ZoneOffset.UTC);

    private final SupplierInvoiceRepository supplierInvoiceRepository;
    private final ReconciliationResultRepository reconciliationResultRepository;
    private final OdooIntegrationClient odooClient;
    private final OmnichannelNotificationClient notificationClient;
    private final ThreeWayMatchingService matchingService;
    private final ImmutableAuditLogService auditLogService;

    public ReconciliationOrchestratorService(
            SupplierInvoiceRepository supplierInvoiceRepository,
            ReconciliationResultRepository reconciliationResultRepository,
            OdooIntegrationClient odooClient,
            OmnichannelNotificationClient notificationClient,
            ThreeWayMatchingService matchingService,
            ImmutableAuditLogService auditLogService) {
        this.supplierInvoiceRepository = supplierInvoiceRepository;
        this.reconciliationResultRepository = reconciliationResultRepository;
        this.odooClient = odooClient;
        this.notificationClient = notificationClient;
        this.matchingService = matchingService;
        this.auditLogService = auditLogService;
    }

    @Transactional
    public void processSupplierInvoice(SupplierInvoiceEventDto event) {
        if (event == null || event.getPayload() == null) {
            throw new IllegalArgumentException("Supplier invoice event payload is missing");
        }

        SupplierInvoiceEventDto.Payload payload = event.getPayload();
        String invoiceUuid = payload.getInvoiceUuid();
        if (invoiceUuid == null || invoiceUuid.isBlank()) {
            throw new IllegalArgumentException("invoice_uuid is required");
        }

        Optional<SupplierInvoice> existing = supplierInvoiceRepository.findByInvoiceUuid(invoiceUuid);
        if (existing.isPresent()) {
            log.info("Skipping duplicate supplier invoice event for invoice_uuid={}", invoiceUuid);
            return;
        }

        Instant now = Instant.now();

        SupplierInvoice invoiceEntity = new SupplierInvoice();
        invoiceEntity.setInvoiceUuid(invoiceUuid);
        invoiceEntity.setInvoiceTemplate(payload.getInvoiceTemplate());
        invoiceEntity.setInvoiceNumber(payload.getInvoiceNumber());
        invoiceEntity.setVendorTaxCode(payload.getSeller() != null ? payload.getSeller().getTaxCode() : "");
        invoiceEntity.setPoReference(payload.getPoReference());
        invoiceEntity.setGrandTotalAmount(payload.getGrandTotalAmount());
        invoiceEntity.setRawXmlHash(payload.getRawXmlHash());
        invoiceEntity.setReceivedAt(now);
        SupplierInvoice savedInvoice = supplierInvoiceRepository.save(invoiceEntity);

        OdooPoGrnSummaryDto poSummary = odooClient.getPoGrnSummary(payload.getPoReference());
        ThreeWayMatchingService.MatchingOutcome outcome = matchingService.reconcile(payload, poSummary);

        String reconciliationCode = "REC-" + DATE_PART_FMT.format(now) + "-"
                + UUID.randomUUID().toString().substring(0, 4).toUpperCase();

        ReconciliationResult result = new ReconciliationResult();
        result.setReconciliationCode(reconciliationCode);
        result.setSupplierInvoice(savedInvoice);
        result.setPoNumber(payload.getPoReference());
        result.setGrnNumber(outcome.getGrnNumbers());
        result.setMatchStatus(outcome.getMatchStatus());
        result.setPaymentAuthorization(outcome.getPaymentAuthorization());
        result.setDiscrepancyDetails(outcome.getDiscrepancies());
        result.setReconciledAt(now);
        reconciliationResultRepository.save(result);

        Map<String, Object> snapshotBefore = buildSnapshotBefore(payload, poSummary);
        Map<String, Object> snapshotAfter = buildSnapshotAfter(reconciliationCode, outcome);

        ImmutableAuditLog auditLog = auditLogService.recordAuditLog(
                "THREE_WAY_MATCHING",
                payload.getPoReference(),
                "AUTO_RECONCILE_EVALUATED",
                snapshotBefore,
                snapshotAfter);

        OdooReconciliationCallbackDto callback = new OdooReconciliationCallbackDto();
        callback.setReconciliationId(reconciliationCode);
        callback.setPoNumber(payload.getPoReference());
        callback.setSupplierInvoiceNumber(payload.getInvoiceNumber());
        callback.setMatchStatus(outcome.getMatchStatus());
        callback.setPaymentAuthorization(outcome.getPaymentAuthorization());
        callback.setDiscrepancies(outcome.getDiscrepancies());
        callback.setAuditHash(auditLog.getCurrentHash());

        odooClient.sendReconciliationCallback(callback);

        if ("DISCREPANCY".equals(outcome.getMatchStatus())) {
            notificationClient.sendDiscrepancyAlert(
                    reconciliationCode,
                    payload.getPoReference(),
                    payload.getInvoiceNumber(),
                    outcome.getDiscrepancies());
        }

        log.info("Completed 3-way reconciliation {} for PO {} / Invoice {} -> {}",
                reconciliationCode, payload.getPoReference(), payload.getInvoiceNumber(), outcome.getMatchStatus());
    }

    private static Map<String, Object> buildSnapshotBefore(
            SupplierInvoiceEventDto.Payload invoice,
            OdooPoGrnSummaryDto poSummary) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("invoice_uuid", invoice.getInvoiceUuid());
        map.put("invoice_number", invoice.getInvoiceNumber());
        map.put("raw_xml_hash", invoice.getRawXmlHash());
        map.put("po_number", poSummary.getPoNumber());
        map.put("po_status", poSummary.getPoStatus());
        map.put("vendor_tax_code", poSummary.getVendorTaxCode());
        map.put("invoice_item_count", invoice.getItems() != null ? invoice.getItems().size() : 0);
        map.put("grn_count", poSummary.getGrnDocuments() != null ? poSummary.getGrnDocuments().size() : 0);
        return map;
    }

    private static Map<String, Object> buildSnapshotAfter(
            String reconciliationCode,
            ThreeWayMatchingService.MatchingOutcome outcome) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("reconciliation_code", reconciliationCode);
        map.put("match_status", outcome.getMatchStatus());
        map.put("payment_authorization", outcome.getPaymentAuthorization());
        map.put("grn_number", outcome.getGrnNumbers());
        map.put("discrepancy_count", outcome.getDiscrepancies().size());
        return map;
    }
}
