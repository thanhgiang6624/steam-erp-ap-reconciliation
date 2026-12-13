package com.steamerp.apreconciliation.repository;

import com.steamerp.apreconciliation.entity.ReconciliationResult;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface ReconciliationResultRepository extends JpaRepository<ReconciliationResult, UUID> {

    List<ReconciliationResult> findAllByOrderByReconciledAtDesc();

    List<ReconciliationResult> findByPoNumberOrderByReconciledAtDesc(String poNumber);
}
