using System.Text.Json.Serialization;

namespace EInvoiceGateway.Models;

public class SupplierInvoiceEvent
{
    [JsonPropertyName("event_id")]
    public string EventId { get; set; } = string.Empty;

    [JsonPropertyName("event_type")]
    public string EventType { get; set; } = "invoice.supplier.verified";

    [JsonPropertyName("occurred_at")]
    public string OccurredAt { get; set; } = string.Empty;

    [JsonPropertyName("payload")]
    public SupplierInvoicePayload Payload { get; set; } = new();
}

public class SupplierInvoicePayload
{
    [JsonPropertyName("invoice_uuid")]
    public string InvoiceUuid { get; set; } = string.Empty;

    [JsonPropertyName("invoice_template")]
    public string InvoiceTemplate { get; set; } = string.Empty;

    [JsonPropertyName("invoice_number")]
    public string InvoiceNumber { get; set; } = string.Empty;

    [JsonPropertyName("invoice_date")]
    public string InvoiceDate { get; set; } = string.Empty;

    [JsonPropertyName("po_reference")]
    public string PoReference { get; set; } = string.Empty;

    [JsonPropertyName("seller")]
    public PartyInfoDto Seller { get; set; } = new();

    [JsonPropertyName("buyer")]
    public PartyInfoDto Buyer { get; set; } = new();

    [JsonPropertyName("signature_verification")]
    public SignatureVerificationDto SignatureVerification { get; set; } = new();

    [JsonPropertyName("items")]
    public List<SupplierInvoiceItemDto> Items { get; set; } = new();

    [JsonPropertyName("grand_total_before_tax")]
    public decimal GrandTotalBeforeTax { get; set; }

    [JsonPropertyName("grand_total_tax")]
    public decimal GrandTotalTax { get; set; }

    [JsonPropertyName("grand_total_amount")]
    public decimal GrandTotalAmount { get; set; }

    [JsonPropertyName("raw_xml_hash")]
    public string RawXmlHash { get; set; } = string.Empty;
}

public class PartyInfoDto
{
    [JsonPropertyName("tax_code")]
    public string TaxCode { get; set; } = string.Empty;

    [JsonPropertyName("company_name")]
    public string CompanyName { get; set; } = string.Empty;
}

public class SignatureVerificationDto
{
    [JsonPropertyName("is_valid")]
    public bool IsValid { get; set; }

    [JsonPropertyName("certificate_serial")]
    public string CertificateSerial { get; set; } = string.Empty;

    [JsonPropertyName("signed_timestamp")]
    public string SignedTimestamp { get; set; } = string.Empty;
}

public class SupplierInvoiceItemDto
{
    [JsonPropertyName("line_no")]
    public int LineNo { get; set; }

    [JsonPropertyName("product_code")]
    public string ProductCode { get; set; } = string.Empty;

    [JsonPropertyName("product_name")]
    public string ProductName { get; set; } = string.Empty;

    [JsonPropertyName("quantity")]
    public decimal Quantity { get; set; }

    [JsonPropertyName("unit_price")]
    public decimal UnitPrice { get; set; }

    [JsonPropertyName("vat_rate")]
    public decimal VatRate { get; set; }

    [JsonPropertyName("amount_before_tax")]
    public decimal AmountBeforeTax { get; set; }

    [JsonPropertyName("tax_amount")]
    public decimal TaxAmount { get; set; }

    [JsonPropertyName("total_amount")]
    public decimal TotalAmount { get; set; }
}
