using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using EInvoiceGateway.Models;

namespace EInvoiceGateway.Middleware;

/// <summary>
/// Enforces X-Internal-Api-Key authentication on /api/v1/* endpoints.
/// </summary>
public class InternalApiKeyMiddleware
{
    private const string HeaderName = "X-Internal-Api-Key";
    private readonly RequestDelegate _next;
    private readonly IConfiguration _configuration;
    private readonly ILogger<InternalApiKeyMiddleware> _logger;

    public InternalApiKeyMiddleware(
        RequestDelegate next,
        IConfiguration configuration,
        ILogger<InternalApiKeyMiddleware> logger)
    {
        _next = next;
        _configuration = configuration;
        _logger = logger;
    }

    public async Task InvokeAsync(HttpContext context)
    {
        var path = context.Request.Path.Value ?? string.Empty;

        if (!path.StartsWith("/api/v1/", StringComparison.OrdinalIgnoreCase))
        {
            await _next(context);
            return;
        }

        var expectedKey = ResolveExpectedApiKey();
        if (string.IsNullOrWhiteSpace(expectedKey))
        {
            _logger.LogError("Internal API key is not configured (INTERNAL_SERVICE_SECRET / ODOO_API_KEY / InternalApiKey).");
            await WriteUnauthorizedAsync(context, "Internal API key is not configured on server.");
            return;
        }

        if (!context.Request.Headers.TryGetValue(HeaderName, out var providedValues))
        {
            await WriteUnauthorizedAsync(context, $"Missing required header {HeaderName}.");
            return;
        }

        var providedKey = providedValues.ToString();
        if (!FixedTimeEquals(providedKey, expectedKey))
        {
            _logger.LogWarning("Rejected request to {Path} due to invalid {Header}.", path, HeaderName);
            await WriteUnauthorizedAsync(context, $"Invalid {HeaderName}.");
            return;
        }

        await _next(context);
    }

    private string? ResolveExpectedApiKey()
    {
        var candidates = new[]
        {
            _configuration["INTERNAL_SERVICE_SECRET"],
            _configuration["ODOO_API_KEY"],
            _configuration["InternalApiKey"]
        };

        return candidates.FirstOrDefault(v => !string.IsNullOrWhiteSpace(v));
    }

    private static bool FixedTimeEquals(string provided, string expected)
    {
        var a = Encoding.UTF8.GetBytes(provided);
        var b = Encoding.UTF8.GetBytes(expected);
        return CryptographicOperations.FixedTimeEquals(a, b);
    }

    private static async Task WriteUnauthorizedAsync(HttpContext context, string detail)
    {
        context.Response.StatusCode = StatusCodes.Status401Unauthorized;
        context.Response.ContentType = "application/json";

        var envelope = ApiEnvelope<object>.Fail(
            "ERR_UNAUTHORIZED",
            "Xác thực dịch vụ nội bộ thất bại.",
            new List<ApiErrorDetail>
            {
                new() { Field = HeaderName, Detail = detail }
            });

        await context.Response.WriteAsync(JsonSerializer.Serialize(envelope));
    }
}
