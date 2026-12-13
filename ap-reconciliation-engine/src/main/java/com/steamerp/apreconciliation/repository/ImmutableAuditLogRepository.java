package com.steamerp.apreconciliation.repository;

import com.steamerp.apreconciliation.entity.ImmutableAuditLog;
import org.springframework.data.repository.Repository;

import java.util.List;
import java.util.Optional;

/**
 * Append-only repository for immutable_audit_logs.
 * Intentionally extends Spring Data Repository<T, ID> with NO update or delete methods.
 */
public interface ImmutableAuditLogRepository extends Repository<ImmutableAuditLog, Long> {

    ImmutableAuditLog save(ImmutableAuditLog entity);

    Optional<ImmutableAuditLog> findTopByOrderByIdDesc();

    List<ImmutableAuditLog> findAllByOrderByIdAsc();

    List<ImmutableAuditLog> findByReferenceNumberOrderByIdAsc(String referenceNumber);
}
