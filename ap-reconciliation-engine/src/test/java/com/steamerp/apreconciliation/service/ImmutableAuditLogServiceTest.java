package com.steamerp.apreconciliation.service;

import com.steamerp.apreconciliation.entity.ImmutableAuditLog;
import com.steamerp.apreconciliation.repository.ImmutableAuditLogRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ImmutableAuditLogServiceTest {

    private final List<ImmutableAuditLog> store = new ArrayList<>();
    private ImmutableAuditLogService auditLogService;

    @BeforeEach
    void setUp() {
        store.clear();
        ImmutableAuditLogRepository repo = mock(ImmutableAuditLogRepository.class);
        when(repo.save(any(ImmutableAuditLog.class))).thenAnswer(inv -> {
            ImmutableAuditLog entry = inv.getArgument(0);
            if (entry.getId() == null) {
                entry.setId((long) (store.size() + 1));
            }
            store.add(entry);
            return entry;
        });
        when(repo.findTopByOrderByIdDesc()).thenAnswer(inv ->
                store.isEmpty() ? Optional.empty() : Optional.of(store.get(store.size() - 1)));
        when(repo.findAllByOrderByIdAsc()).thenAnswer(inv -> new ArrayList<>(store));

        auditLogService = new ImmutableAuditLogService(repo);
    }

    @Test
    void tc040_sequentialRecordsFormValidHashChainFromGenesis() {
        for (int i = 1; i <= 3; i++) {
            auditLogService.recordAuditLog(
                    "THREE_WAY_MATCHING",
                    "PO-2026-003" + i,
                    "AUTO_RECONCILE_EVALUATED",
                    Map.of("amount", new BigDecimal("11500000")),
                    Map.of("match_status", "MATCHED"));
        }

        assertEquals(ImmutableAuditLogService.GENESIS_HASH, store.get(0).getPreviousHash());
        assertEquals(store.get(0).getCurrentHash(), store.get(1).getPreviousHash());
        assertEquals(store.get(1).getCurrentHash(), store.get(2).getPreviousHash());

        var verification = auditLogService.verifyChainIntegrity();
        assertTrue(verification.isValid());
        assertEquals(3, verification.getTotalRecords());
    }

    @Test
    void tc041_tamperedSnapshotBreaksChainVerification() {
        auditLogService.recordAuditLog("THREE_WAY_MATCHING", "PO-1", "EVAL", Map.of("a", 1), Map.of("status", "MATCHED"));
        auditLogService.recordAuditLog("THREE_WAY_MATCHING", "PO-2", "EVAL", Map.of("a", 2), Map.of("status", "DISCREPANCY"));
        auditLogService.recordAuditLog("THREE_WAY_MATCHING", "PO-3", "EVAL", Map.of("a", 3), Map.of("status", "MATCHED"));

        Map<String, Object> tampered = new LinkedHashMap<>();
        tampered.put("status", "MATCHED");
        store.get(1).setSnapshotAfter(tampered);

        var verification = auditLogService.verifyChainIntegrity();
        assertFalse(verification.isValid());
        assertEquals(2L, verification.getBrokenAtId());
    }

    @Test
    void tc043_numericCanonicalizationMatchesAcrossJsonbRoundTrip() {
        auditLogService.recordAuditLog(
                "THREE_WAY_MATCHING",
                "PO-2026-0031",
                "AUTO_RECONCILE_EVALUATED",
                Map.of("unit_price", new BigDecimal("11500000")),
                Map.of("discrepancy_count", 0));

        // Simulate JSONB deserialization returning 11500000.00
        store.get(0).setSnapshotBefore(Map.of("unit_price", new BigDecimal("11500000.00")));
        var verification = auditLogService.verifyChainIntegrity();
        assertTrue(verification.isValid());
    }
}
