package com.steamerp.apreconciliation.service;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.steamerp.apreconciliation.entity.ImmutableAuditLog;
import com.steamerp.apreconciliation.repository.ImmutableAuditLogRepository;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Append-only SHA-256 hash-chained audit trail service for AP reconciliation decisions.
 */
@Service
public class ImmutableAuditLogService {

    public static final String GENESIS_HASH =
            "GENESIS_0000000000000000000000000000000000000000000000000000000000000000";

    private final ImmutableAuditLogRepository auditLogRepository;
    private final ObjectMapper canonicalMapper;

    public ImmutableAuditLogService(ImmutableAuditLogRepository auditLogRepository) {
        this.auditLogRepository = auditLogRepository;
        this.canonicalMapper = new ObjectMapper();
        this.canonicalMapper.configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);
    }

    public synchronized ImmutableAuditLog recordAuditLog(
            String entityType,
            String referenceNumber,
            String action,
            Map<String, Object> snapshotBefore,
            Map<String, Object> snapshotAfter) {

        Optional<ImmutableAuditLog> latest = auditLogRepository.findTopByOrderByIdDesc();
        String previousHash = latest.map(ImmutableAuditLog::getCurrentHash).orElse(GENESIS_HASH);

        String auditCode = "AUD-" + UUID.randomUUID().toString().substring(0, 12).toUpperCase();
        Instant createdAt = Instant.now().truncatedTo(ChronoUnit.MILLIS);

        String currentHash = computeChainHash(
                previousHash,
                auditCode,
                entityType,
                referenceNumber,
                action,
                snapshotBefore,
                snapshotAfter,
                createdAt);

        ImmutableAuditLog log = new ImmutableAuditLog();
        log.setAuditCode(auditCode);
        log.setEntityType(entityType);
        log.setReferenceNumber(referenceNumber);
        log.setAction(action);
        log.setSnapshotBefore(snapshotBefore);
        log.setSnapshotAfter(snapshotAfter);
        log.setPreviousHash(previousHash);
        log.setCurrentHash(currentHash);
        log.setCreatedAt(createdAt);

        return auditLogRepository.save(log);
    }

    public ChainVerificationResult verifyChainIntegrity() {
        List<ImmutableAuditLog> logs = auditLogRepository.findAllByOrderByIdAsc();
        if (logs.isEmpty()) {
            return new ChainVerificationResult(true, 0, null, "Audit chain is empty (genesis state valid).", GENESIS_HASH);
        }

        String expectedPreviousHash = GENESIS_HASH;
        for (ImmutableAuditLog entry : logs) {
            if (!expectedPreviousHash.equals(entry.getPreviousHash())) {
                return new ChainVerificationResult(
                        false,
                        logs.size(),
                        entry.getId(),
                        "Chain link broken at audit id=" + entry.getId()
                                + " (expected previous_hash=" + expectedPreviousHash
                                + ", found=" + entry.getPreviousHash() + ")",
                        entry.getCurrentHash());
            }

            Instant normalizedTime = entry.getCreatedAt().truncatedTo(ChronoUnit.MILLIS);
            String recomputed = computeChainHash(
                    entry.getPreviousHash(),
                    entry.getAuditCode(),
                    entry.getEntityType(),
                    entry.getReferenceNumber(),
                    entry.getAction(),
                    entry.getSnapshotBefore(),
                    entry.getSnapshotAfter(),
                    normalizedTime);

            if (!recomputed.equals(entry.getCurrentHash())) {
                return new ChainVerificationResult(
                        false,
                        logs.size(),
                        entry.getId(),
                        "Hash tampering detected at audit id=" + entry.getId()
                                + " (expected current_hash=" + recomputed
                                + ", stored=" + entry.getCurrentHash() + ")",
                        entry.getCurrentHash());
            }

            expectedPreviousHash = entry.getCurrentHash();
        }

        return new ChainVerificationResult(
                true,
                logs.size(),
                null,
                "All " + logs.size() + " immutable audit log records verified cleanly.",
                expectedPreviousHash);
    }

    private String computeChainHash(
            String previousHash,
            String auditCode,
            String entityType,
            String referenceNumber,
            String action,
            Map<String, Object> snapshotBefore,
            Map<String, Object> snapshotAfter,
            Instant createdAt) {

        String beforeJson = canonicalizeToJson(snapshotBefore);
        String afterJson = canonicalizeToJson(snapshotAfter);

        String payload = String.join("|",
                previousHash,
                auditCode,
                entityType,
                referenceNumber,
                action,
                beforeJson,
                afterJson,
                String.valueOf(createdAt.toEpochMilli()));

        return "sha256:" + sha256Hex(payload);
    }

    private String canonicalizeToJson(Object value) {
        try {
            Object normalized = normalizeForCanonicalJson(value);
            return canonicalMapper.writeValueAsString(normalized);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize canonical audit snapshot", ex);
        }
    }

    private Object normalizeForCanonicalJson(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> sorted = new TreeMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                sorted.put(String.valueOf(entry.getKey()), normalizeForCanonicalJson(entry.getValue()));
            }
            return sorted;
        }
        if (value instanceof List<?> list) {
            List<Object> normalizedList = new ArrayList<>(list.size());
            for (Object item : list) {
                normalizedList.add(normalizeForCanonicalJson(item));
            }
            return normalizedList;
        }
        if (value instanceof BigDecimal bd) {
            return bd.stripTrailingZeros().toPlainString();
        }
        if (value instanceof Number num) {
            // Normalize numeric representation consistently across in-memory Java types and JSONB round-trips
            return new BigDecimal(num.toString()).stripTrailingZeros().toPlainString();
        }
        return value;
    }

    private static String sha256Hex(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", ex);
        }
    }

    public static class ChainVerificationResult {
        @JsonProperty("valid")
        private final boolean valid;

        @JsonProperty("total_records")
        private final int totalRecords;

        @JsonProperty("broken_at_id")
        private final Long brokenAtId;

        @JsonProperty("message")
        private final String message;

        @JsonProperty("latest_hash")
        private final String latestHash;

        public ChainVerificationResult(
                boolean valid,
                int totalRecords,
                Long brokenAtId,
                String message,
                String latestHash) {
            this.valid = valid;
            this.totalRecords = totalRecords;
            this.brokenAtId = brokenAtId;
            this.message = message;
            this.latestHash = latestHash;
        }

        public boolean isValid() {
            return valid;
        }

        public int getTotalRecords() {
            return totalRecords;
        }

        public Long getBrokenAtId() {
            return brokenAtId;
        }

        public String getMessage() {
            return message;
        }

        public String getLatestHash() {
            return latestHash;
        }
    }
}
