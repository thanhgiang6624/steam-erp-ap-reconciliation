using System.Text.Json.Serialization;

namespace EInvoiceGateway.Models;

public class TuitionInvoiceIssueRequest
{
    [JsonPropertyName("idempotency_key")]
    public string IdempotencyKey { get; set; } = string.Empty;

    [JsonPropertyName("order_name")]
    public string OrderName { get; set; } = string.Empty;

    [JsonPropertyName("issue_date")]
    public DateTimeOffset? IssueDate { get; set; }

    [JsonPropertyName("buyer")]
    public TuitionBuyerDto Buyer { get; set; } = new();

    [JsonPropertyName("items")]
    public List<TuitionInvoiceItemDto> Items { get; set; } = new();

    [JsonPropertyName("total_amount")]
    public decimal TotalAmount { get; set; }

    [JsonPropertyName("currency")]
    public string Currency { get; set; } = "VND";
}

public class TuitionBuyerDto
{
    [JsonPropertyName("buyer_name")]
    public string BuyerName { get; set; } = string.Empty;

    [JsonPropertyName("student_name")]
    public string StudentName { get; set; } = string.Empty;

    [JsonPropertyName("tax_code")]
    public string? TaxCode { get; set; }

    [JsonPropertyName("address")]
    public string? Address { get; set; }

    [JsonPropertyName("email")]
    public string? Email { get; set; }
}

public class TuitionInvoiceItemDto
{
    [JsonPropertyName("line_no")]
    public int LineNo { get; set; }

    [JsonPropertyName("item_code")]
    public string ItemCode { get; set; } = string.Empty;

    [JsonPropertyName("item_name")]
    public string ItemName { get; set; } = string.Empty;

    [JsonPropertyName("unit")]
    public string Unit { get; set; } = string.Empty;

    [JsonPropertyName("quantity")]
    public decimal Quantity { get; set; }

    [JsonPropertyName("unit_price")]
    public decimal UnitPrice { get; set; }

    [JsonPropertyName("vat_rate")]
    public decimal VatRate { get; set; }

    [JsonPropertyName("line_total")]
    public decimal LineTotal { get; set; }
}

public class TuitionInvoiceIssuedResponse
{
    [JsonPropertyName("invoice_template")]
    public string InvoiceTemplate { get; set; } = string.Empty;

    [JsonPropertyName("invoice_number")]
    public string InvoiceNumber { get; set; } = string.Empty;

    [JsonPropertyName("lookup_code")]
    public string LookupCode { get; set; } = string.Empty;

    [JsonPropertyName("signed_at")]
    public string SignedAt { get; set; } = string.Empty;

    [JsonPropertyName("signature_serial")]
    public string SignatureSerial { get; set; } = string.Empty;

    [JsonPropertyName("xml_storage_path")]
    public string XmlStoragePath { get; set; } = string.Empty;
}
