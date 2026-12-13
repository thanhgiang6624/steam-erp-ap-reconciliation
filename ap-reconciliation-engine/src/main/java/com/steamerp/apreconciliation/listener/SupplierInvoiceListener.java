package com.steamerp.apreconciliation.listener;

import com.steamerp.apreconciliation.config.RabbitMqConfig;
import com.steamerp.apreconciliation.dto.SupplierInvoiceEventDto;
import com.steamerp.apreconciliation.service.ReconciliationOrchestratorService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

/**
 * Consumes verified supplier invoice events from RabbitMQ and triggers 3-way reconciliation.
 */
@Component
public class SupplierInvoiceListener {

    private static final Logger log = LoggerFactory.getLogger(SupplierInvoiceListener.class);
    private final ReconciliationOrchestratorService orchestratorService;

    public SupplierInvoiceListener(ReconciliationOrchestratorService orchestratorService) {
        this.orchestratorService = orchestratorService;
    }

    @RabbitListener(queues = RabbitMqConfig.RECONCILIATION_QUEUE)
    public void onSupplierInvoiceVerified(SupplierInvoiceEventDto event) {
        String invoiceUuid = event != null && event.getPayload() != null
                ? event.getPayload().getInvoiceUuid()
                : "UNKNOWN";
        log.info("Received RabbitMQ event {} for invoice_uuid={}",
                event != null ? event.getEventId() : "NULL", invoiceUuid);

        orchestratorService.processSupplierInvoice(event);
    }
}
