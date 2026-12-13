package com.steamerp.apreconciliation.service;

import com.steamerp.apreconciliation.dto.ApiEnvelope;
import com.steamerp.apreconciliation.dto.OdooPoGrnSummaryDto;
import com.steamerp.apreconciliation.dto.OdooReconciliationCallbackDto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

/**
 * REST client for communicating with Project 1 (Odoo Core ERP) procurement endpoints.
 */
@Service
public class OdooIntegrationClient {

    private static final Logger log = LoggerFactory.getLogger(OdooIntegrationClient.class);
    private static final String API_KEY_HEADER = "X-Internal-Api-Key";

    private final RestTemplate restTemplate;
    private final String odooBaseUrl;
    private final String internalApiKey;

    public OdooIntegrationClient(
            RestTemplate restTemplate,
            @Value("${erp.odoo-base-url}") String odooBaseUrl,
            @Value("${erp.internal-api-key}") String internalApiKey) {
        this.restTemplate = restTemplate;
        this.odooBaseUrl = odooBaseUrl.replaceAll("/+$", "");
        this.internalApiKey = internalApiKey;
    }

    public OdooPoGrnSummaryDto getPoGrnSummary(String poNumber) {
        String url = odooBaseUrl + "/api/v1/erp/procurement/po-grn-summary/" + poNumber;
        HttpHeaders headers = buildHeaders();
        HttpEntity<Void> entity = new HttpEntity<>(headers);

        ResponseEntity<ApiEnvelope<OdooPoGrnSummaryDto>> response = restTemplate.exchange(
                url,
                HttpMethod.GET,
                entity,
                new ParameterizedTypeReference<>() {
                });

        ApiEnvelope<OdooPoGrnSummaryDto> envelope = response.getBody();
        if (envelope == null || !envelope.isSuccess() || envelope.getData() == null) {
            throw new IllegalStateException("Failed to fetch PO/GRN summary from Odoo for PO " + poNumber);
        }

        return envelope.getData();
    }

    public void sendReconciliationCallback(OdooReconciliationCallbackDto callback) {
        String url = odooBaseUrl + "/api/v1/erp/procurement/reconciliation-callback";
        HttpHeaders headers = buildHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        HttpEntity<OdooReconciliationCallbackDto> entity = new HttpEntity<>(callback, headers);

        ResponseEntity<String> response = restTemplate.exchange(url, HttpMethod.POST, entity, String.class);
        log.info("Odoo reconciliation callback for PO {} completed with status {}",
                callback.getPoNumber(), response.getStatusCode());
    }

    private HttpHeaders buildHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.set(API_KEY_HEADER, internalApiKey);
        return headers;
    }
}
