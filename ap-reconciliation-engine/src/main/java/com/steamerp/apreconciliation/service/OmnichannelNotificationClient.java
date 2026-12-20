package com.steamerp.apreconciliation.service;

import com.steamerp.apreconciliation.dto.DiscrepancyDetailDto;
import com.steamerp.apreconciliation.dto.HubAlertDto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

/**
 * Dispatches AP discrepancy alerts to Project 2 (Omnichannel Hub -> Telegram Chief Accountant).
 */
@Service
public class OmnichannelNotificationClient {

    private static final Logger log = LoggerFactory.getLogger(OmnichannelNotificationClient.class);
    private static final String API_KEY_HEADER = "X-Internal-Api-Key";

    private final RestTemplate restTemplate;
    private final String hubBaseUrl;
    private final String internalApiKey;

    public OmnichannelNotificationClient(
            RestTemplate restTemplate,
            @Value("${erp.omnichannel-hub-url}") String hubBaseUrl,
            @Value("${erp.internal-api-key}") String internalApiKey) {
        this.restTemplate = restTemplate;
        this.hubBaseUrl = hubBaseUrl.replaceAll("/+$", "");
        this.internalApiKey = internalApiKey;
    }

    public void sendDiscrepancyAlert(
            String reconciliationCode,
            String poNumber,
            String supplierInvoiceNumber,
            List<DiscrepancyDetailDto> discrepancies) {

        String url = hubBaseUrl + "/api/v1/hub/notifications/asset-maintenance";

        HubAlertDto alert = new HubAlertDto();
        alert.setAlertId("AP-DISC-" + reconciliationCode);
        alert.setAssetCode(poNumber);
        alert.setAssetName("AP 3-Way Matching Discrepancy - Inv #" + supplierInvoiceNumber);
        alert.setBranchName("Kế toán & Mua sắm (AP Reconciliation)");
        alert.setMaintenanceType("AP_RECONCILIATION_DISCREPANCY");
        alert.setDueDate(LocalDate.now(ZoneOffset.UTC).toString());
        alert.setUsageHours(0);
        alert.setReconciliationId(reconciliationCode);
        alert.setPoNumber(poNumber);
        alert.setSupplierInvoiceNumber(supplierInvoiceNumber);
        alert.setDiscrepancies(discrepancies);
        String summaryText = "Phát hiện sai lệch đối soát 3 chiều cho PO " + poNumber
                + " / Hóa đơn " + supplierInvoiceNumber
                + " (" + discrepancies.size() + " lỗi). Đã khóa thanh toán.";
        alert.setSummary(summaryText);
        alert.setMessage(summaryText);

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set(API_KEY_HEADER, internalApiKey);

        try {
            restTemplate.exchange(url, HttpMethod.POST, new HttpEntity<>(alert, headers), String.class);
            log.info("Dispatched AP discrepancy alert {} to Omnichannel Hub", alert.getAlertId());
        } catch (Exception ex) {
            log.warn("Failed to notify Omnichannel Hub for discrepancy {} (non-fatal): {}",
                    reconciliationCode, ex.getMessage());
        }
    }
}
