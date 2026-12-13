package com.steamerp.apreconciliation.controller;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.steamerp.apreconciliation.dto.ApiEnvelope;
import com.steamerp.apreconciliation.dto.DiscrepancyDetailDto;
import com.steamerp.apreconciliation.entity.ImmutableAuditLog;
import com.steamerp.apreconciliation.entity.ReconciliationResult;
import com.steamerp.apreconciliation.repository.ImmutableAuditLogRepository;
import com.steamerp.apreconciliation.repository.ReconciliationResultRepository;
import com.steamerp.apreconciliation.service.ImmutableAuditLogService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

@RestController
public class ReconciliationController {

    private static final DateTimeFormatter ISO_UTC =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'").withZone(ZoneOffset.UTC);

    private final ReconciliationResultRepository reconciliationResultRepository;
    private final ImmutableAuditLogRepository auditLogRepository;
    private final ImmutableAuditLogService auditLogService;

    public ReconciliationController(
            ReconciliationResultRepository reconciliationResultRepository,
            ImmutableAuditLogRepository auditLogRepository,
            ImmutableAuditLogService auditLogService) {
        this.reconciliationResultRepository = reconciliationResultRepository;
        this.auditLogRepository = auditLogRepository;
        this.auditLogService = auditLogService;
    }

    @GetMapping("/health")
    public ResponseEntity<ApiEnvelope<HealthDto>> health() {
        return ResponseEntity.ok(ApiEnvelope.ok(
                "HEALTH_OK",
                "AP Reconciliation Engine is healthy.",
                new HealthDto("ap-reconciliation-engine", "UP")));
    }

    @GetMapping("/api/v1/ap/reconciliations")
    public ResponseEntity<ApiEnvelope<List<ReconciliationViewDto>>> listReconciliations() {
        List<ReconciliationViewDto> views = reconciliationResultRepository.findAllByOrderByReconciledAtDesc()
                .stream()
                .map(ReconciliationViewDto::fromEntity)
                .toList();

        return ResponseEntity.ok(ApiEnvelope.ok(
                "RECONCILIATIONS_LISTED",
                "Lấy danh sách kết quả đối soát 3 chiều thành công.",
                views));
    }

    @GetMapping("/api/v1/ap/reconciliations/{poNumber}")
    public ResponseEntity<ApiEnvelope<List<ReconciliationViewDto>>> getReconciliationsByPo(
            @PathVariable("poNumber") String poNumber) {
        List<ReconciliationViewDto> views = reconciliationResultRepository
                .findByPoNumberOrderByReconciledAtDesc(poNumber)
                .stream()
                .map(ReconciliationViewDto::fromEntity)
                .toList();

        return ResponseEntity.ok(ApiEnvelope.ok(
                "RECONCILIATIONS_BY_PO",
                "Lấy kết quả đối soát cho PO " + poNumber + " thành công.",
                views));
    }

    @GetMapping("/api/v1/ap/audit-logs")
    public ResponseEntity<ApiEnvelope<List<AuditLogViewDto>>> listAuditLogs() {
        List<AuditLogViewDto> views = auditLogRepository.findAllByOrderByIdAsc()
                .stream()
                .map(AuditLogViewDto::fromEntity)
                .toList();

        return ResponseEntity.ok(ApiEnvelope.ok(
                "AUDIT_LOGS_LISTED",
                "Lấy lịch sử kiểm toán bất biến thành công.",
                views));
    }

    @GetMapping("/api/v1/ap/audit-logs/verify-chain")
    public ResponseEntity<ApiEnvelope<ImmutableAuditLogService.ChainVerificationResult>> verifyAuditChain() {
        ImmutableAuditLogService.ChainVerificationResult result = auditLogService.verifyChainIntegrity();
        return ResponseEntity.ok(ApiEnvelope.ok(
                result.isValid() ? "AUDIT_CHAIN_VALID" : "ERR_AUDIT_CHAIN_BROKEN",
                result.getMessage(),
                result));
    }

    public static class HealthDto {
        @JsonProperty("service")
        private final String service;

        @JsonProperty("status")
        private final String status;

        public HealthDto(String service, String status) {
            this.service = service;
            this.status = status;
        }

        public String getService() {
            return service;
        }

        public String getStatus() {
            return status;
        }
    }

    public static class ReconciliationViewDto {
        @JsonProperty("reconciliation_code")
        private String reconciliationCode;

        @JsonProperty("invoice_uuid")
        private String invoiceUuid;

        @JsonProperty("invoice_number")
        private String invoiceNumber;

        @JsonProperty("po_number")
        private String poNumber;

        @JsonProperty("grn_number")
        private String grnNumber;

        @JsonProperty("match_status")
        private String matchStatus;

        @JsonProperty("payment_authorization")
        private String paymentAuthorization;

        @JsonProperty("discrepancy_details")
        private List<DiscrepancyDetailDto> discrepancyDetails;

        @JsonProperty("reconciled_at")
        private String reconciledAt;

        public static ReconciliationViewDto fromEntity(ReconciliationResult entity) {
            ReconciliationViewDto dto = new ReconciliationViewDto();
            dto.reconciliationCode = entity.getReconciliationCode();
            dto.invoiceUuid = entity.getSupplierInvoice() != null ? entity.getSupplierInvoice().getInvoiceUuid() : null;
            dto.invoiceNumber = entity.getSupplierInvoice() != null ? entity.getSupplierInvoice().getInvoiceNumber() : null;
            dto.poNumber = entity.getPoNumber();
            dto.grnNumber = entity.getGrnNumber();
            dto.matchStatus = entity.getMatchStatus();
            dto.paymentAuthorization = entity.getPaymentAuthorization();
            dto.discrepancyDetails = entity.getDiscrepancyDetails();
            dto.reconciledAt = formatInstant(entity.getReconciledAt());
            return dto;
        }

        public String getReconciliationCode() {
            return reconciliationCode;
        }

        public String getInvoiceUuid() {
            return invoiceUuid;
        }

        public String getInvoiceNumber() {
            return invoiceNumber;
        }

        public String getPoNumber() {
            return poNumber;
        }

        public String getGrnNumber() {
            return grnNumber;
        }

        public String getMatchStatus() {
            return matchStatus;
        }

        public String getPaymentAuthorization() {
            return paymentAuthorization;
        }

        public List<DiscrepancyDetailDto> getDiscrepancyDetails() {
            return discrepancyDetails;
        }

        public String getReconciledAt() {
            return reconciledAt;
        }
    }

    public static class AuditLogViewDto {
        @JsonProperty("id")
        private Long id;

        @JsonProperty("audit_code")
        private String auditCode;

        @JsonProperty("entity_type")
        private String entityType;

        @JsonProperty("reference_number")
        private String referenceNumber;

        @JsonProperty("action")
        private String action;

        @JsonProperty("snapshot_before")
        private Map<String, Object> snapshotBefore;

        @JsonProperty("snapshot_after")
        private Map<String, Object> snapshotAfter;

        @JsonProperty("previous_hash")
        private String previousHash;

        @JsonProperty("current_hash")
        private String currentHash;

        @JsonProperty("created_at")
        private String createdAt;

        public static AuditLogViewDto fromEntity(ImmutableAuditLog entity) {
            AuditLogViewDto dto = new AuditLogViewDto();
            dto.id = entity.getId();
            dto.auditCode = entity.getAuditCode();
            dto.entityType = entity.getEntityType();
            dto.referenceNumber = entity.getReferenceNumber();
            dto.action = entity.getAction();
            dto.snapshotBefore = entity.getSnapshotBefore();
            dto.snapshotAfter = entity.getSnapshotAfter();
            dto.previousHash = entity.getPreviousHash();
            dto.currentHash = entity.getCurrentHash();
            dto.createdAt = formatInstant(entity.getCreatedAt());
            return dto;
        }

        public Long getId() {
            return id;
        }

        public String getAuditCode() {
            return auditCode;
        }

        public String getEntityType() {
            return entityType;
        }

        public String getReferenceNumber() {
            return referenceNumber;
        }

        public String getAction() {
            return action;
        }

        public Map<String, Object> getSnapshotBefore() {
            return snapshotBefore;
        }

        public Map<String, Object> getSnapshotAfter() {
            return snapshotAfter;
        }

        public String getPreviousHash() {
            return previousHash;
        }

        public String getCurrentHash() {
            return currentHash;
        }

        public String getCreatedAt() {
            return createdAt;
        }
    }

    private static String formatInstant(Instant instant) {
        return instant != null ? ISO_UTC.format(instant) : null;
    }
}
