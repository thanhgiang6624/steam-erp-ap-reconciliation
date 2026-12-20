using System.Globalization;
using System.Text;
using System.Text.Json.Serialization;
using EInvoiceGateway.Models;
using EInvoiceGateway.Services;
using Microsoft.AspNetCore.Mvc;

namespace EInvoiceGateway.Controllers;

[ApiController]
public class EInvoiceController : ControllerBase
{
    private readonly XmlSigningService _xmlSigningService;
    private readonly RedisIdempotencyService _idempotencyService;
    private readonly RabbitMqPublisherService _rabbitMqPublisher;
    private readonly ILogger<EInvoiceController> _logger;

    public EInvoiceController(
        XmlSigningService xmlSigningService,
        RedisIdempotencyService idempotencyService,
        RabbitMqPublisherService rabbitMqPublisher,
        ILogger<EInvoiceController> logger)
    {
        _xmlSigningService = xmlSigningService;
        _idempotencyService = idempotencyService;
        _rabbitMqPublisher = rabbitMqPublisher;
        _logger = logger;
    }

    [HttpGet("/health")]
    public IActionResult Health()
    {
        var data = new HealthStatusDto
        {
            Service = "einvoice-gateway",
            Status = "UP"
        };

        return Ok(ApiEnvelope<HealthStatusDto>.Ok(
            "HEALTH_OK",
            "E-Invoice Gateway is healthy.",
            data));
    }

    [HttpPost("/api/v1/einvoice/tuition/issue")]
    public async Task<IActionResult> IssueTuitionInvoice(
        [FromBody] TuitionInvoiceIssueRequest request,
        CancellationToken cancellationToken)
    {
        var headerKey = Request.Headers["X-Idempotency-Key"].ToString();
        var idempotencyKey = !string.IsNullOrWhiteSpace(headerKey)
            ? headerKey.Trim()
            : request.IdempotencyKey.Trim();

        if (string.IsNullOrWhiteSpace(idempotencyKey))
        {
            return BadRequest(ApiEnvelope<object>.Fail(
                "ERR_MISSING_IDEMPOTENCY_KEY",
                "Thiếu khóa idempotency_key.",
                new List<ApiErrorDetail>
                {
                    new() { Field = "idempotency_key", Detail = "Provide X-Idempotency-Key header or idempotency_key body field." }
                }));
        }

        if (string.IsNullOrWhiteSpace(request.OrderName) || request.Items.Count == 0)
        {
            return BadRequest(ApiEnvelope<object>.Fail(
                "ERR_INVALID_INVOICE_PAYLOAD",
                "Dữ liệu phát hành hóa đơn không hợp lệ.",
                new List<ApiErrorDetail>
                {
                    new() { Field = "order_name/items", Detail = "order_name and at least one item are required." }
                }));
        }

        var numericErrors = new List<ApiErrorDetail>();
        if (request.TotalAmount < 0m)
        {
            numericErrors.Add(new ApiErrorDetail
            {
                Field = "total_amount",
                Detail = "total_amount must be >= 0."
            });
        }

        for (var i = 0; i < request.Items.Count; i++)
        {
            var item = request.Items[i];
            if (item.Quantity <= 0m)
            {
                numericErrors.Add(new ApiErrorDetail
                {
                    Field = $"items[{i}].quantity",
                    Detail = "quantity must be > 0."
                });
            }
            if (item.UnitPrice < 0m)
            {
                numericErrors.Add(new ApiErrorDetail
                {
                    Field = $"items[{i}].unit_price",
                    Detail = "unit_price must be >= 0."
                });
            }
            if (item.VatRate < 0m)
            {
                numericErrors.Add(new ApiErrorDetail
                {
                    Field = $"items[{i}].vat_rate",
                    Detail = "vat_rate must be >= 0."
                });
            }
        }

        if (numericErrors.Count > 0)
        {
            return BadRequest(ApiEnvelope<object>.Fail(
                "ERR_INVALID_INVOICE_PAYLOAD",
                "Giá trị số lượng, đơn giá hoặc tổng tiền hóa đơn không hợp lệ.",
                numericErrors));
        }

        var cached = await _idempotencyService.GetCachedResultAsync<TuitionInvoiceIssuedResponse>(idempotencyKey);
        if (cached is not null)
        {
            _logger.LogInformation("Idempotent replay for tuition invoice key {Key}", idempotencyKey);
            return Ok(ApiEnvelope<TuitionInvoiceIssuedResponse>.Ok(
                "EINVOICE_ISSUED",
                "Hóa đơn điện tử đã được phát hành trước đó (Idempotent replay).",
                cached));
        }

        var seq = await _idempotencyService.GetNextInvoiceSequenceAsync();
        var issued = await _xmlSigningService.IssueAndSignTuitionInvoiceAsync(request, seq, cancellationToken);
        await _idempotencyService.StoreResultAsync(idempotencyKey, issued);

        return StatusCode(
            StatusCodes.Status201Created,
            ApiEnvelope<TuitionInvoiceIssuedResponse>.Ok(
                "EINVOICE_ISSUED",
                "Phát hành và ký số hóa đơn điện tử thành công.",
                issued));
    }

    [HttpPost("/api/v1/einvoice/supplier/upload-xml")]
    [Consumes("multipart/form-data", "application/xml", "text/xml")]
    public async Task<IActionResult> UploadSupplierXml(CancellationToken cancellationToken)
    {
        var rawBytes = await ReadXmlBytesFromRequestAsync(cancellationToken);
        if (rawBytes is null || rawBytes.Length == 0)
        {
            return BadRequest(ApiEnvelope<object>.Fail(
                "ERR_EMPTY_XML_PAYLOAD",
                "Không tìm thấy dữ liệu XML hóa đơn nhà cung cấp.",
                new List<ApiErrorDetail>
                {
                    new() { Field = "file", Detail = "Upload a multipart 'file' or send raw application/xml body." }
                }));
        }

        var (isValid, errorDetail, payload) = _xmlSigningService.VerifyAndParseSupplierInvoice(rawBytes);
        if (!isValid || payload is null)
        {
            return UnprocessableEntity(ApiEnvelope<object>.Fail(
                "ERR_INVALID_XML_SIGNATURE",
                "Chữ ký số XML không hợp lệ hoặc nội dung hóa đơn đã bị chỉnh sửa.",
                new List<ApiErrorDetail>
                {
                    new() { Field = "xml_signature", Detail = errorDetail ?? "Signature verification failed." }
                }));
        }

        var invoiceEvent = new SupplierInvoiceEvent
        {
            EventId = $"EVT-{Guid.NewGuid()}",
            EventType = RabbitMqPublisherService.VerifiedRoutingKey,
            OccurredAt = DateTimeOffset.UtcNow.ToString("yyyy-MM-ddTHH:mm:ssZ", CultureInfo.InvariantCulture),
            Payload = payload
        };

        _rabbitMqPublisher.PublishSupplierInvoiceVerified(invoiceEvent);

        return Accepted(ApiEnvelope<SupplierInvoiceEvent>.Ok(
            "SUPPLIER_INVOICE_VERIFIED",
            "Xác thực chữ ký số XML thành công và đã đẩy sự kiện đối soát lên RabbitMQ.",
            invoiceEvent));
    }

    [HttpPost("/api/v1/einvoice/supplier/sign-sample")]
    [Consumes("multipart/form-data", "application/xml", "text/xml")]
    public async Task<IActionResult> SignSampleSupplierXml(CancellationToken cancellationToken)
    {
        var rawBytes = await ReadXmlBytesFromRequestAsync(cancellationToken);
        if (rawBytes is null || rawBytes.Length == 0)
        {
            return BadRequest(ApiEnvelope<object>.Fail(
                "ERR_EMPTY_XML_PAYLOAD",
                "Không tìm thấy dữ liệu XML để ký mẫu.",
                new List<ApiErrorDetail>
                {
                    new() { Field = "xml", Detail = "Provide raw application/xml body or multipart 'file'." }
                }));
        }

        try
        {
            var rawXml = Encoding.UTF8.GetString(rawBytes);
            var signedXml = _xmlSigningService.SignSampleSupplierXml(rawXml);
            return Content(signedXml, "application/xml", Encoding.UTF8);
        }
        catch (Exception ex)
        {
            return BadRequest(ApiEnvelope<object>.Fail(
                "ERR_MALFORMED_XML",
                "Không thể đọc hoặc ký tài liệu XML.",
                new List<ApiErrorDetail>
                {
                    new() { Field = "xml", Detail = ex.Message }
                }));
        }
    }

    private async Task<byte[]?> ReadXmlBytesFromRequestAsync(CancellationToken cancellationToken)
    {
        if (Request.HasFormContentType)
        {
            var form = await Request.ReadFormAsync(cancellationToken);
            var file = form.Files.GetFile("file") ?? form.Files.FirstOrDefault();
            if (file is null || file.Length == 0)
            {
                return null;
            }

            await using var ms = new MemoryStream();
            await file.CopyToAsync(ms, cancellationToken);
            return ms.ToArray();
        }

        await using var bodyStream = new MemoryStream();
        await Request.Body.CopyToAsync(bodyStream, cancellationToken);
        return bodyStream.ToArray();
    }

    public class HealthStatusDto
    {
        [JsonPropertyName("service")]
        public string Service { get; set; } = string.Empty;

        [JsonPropertyName("status")]
        public string Status { get; set; } = string.Empty;
    }
}
