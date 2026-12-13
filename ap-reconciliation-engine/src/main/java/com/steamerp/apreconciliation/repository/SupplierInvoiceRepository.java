package com.steamerp.apreconciliation.repository;

import com.steamerp.apreconciliation.entity.SupplierInvoice;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface SupplierInvoiceRepository extends JpaRepository<SupplierInvoice, UUID> {

    Optional<SupplierInvoice> findByInvoiceUuid(String invoiceUuid);
}
