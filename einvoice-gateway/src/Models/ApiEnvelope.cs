using System.Text.Json.Serialization;

namespace EInvoiceGateway.Models;

/// <summary>
/// Unified REST API response envelope matching AGENTS.md Section 3.
/// </summary>
public class ApiEnvelope<T>
{
    [JsonPropertyName("success")]
    public bool Success { get; set; }

    [JsonPropertyName("code")]
    public string Code { get; set; } = string.Empty;

    [JsonPropertyName("message")]
    public string Message { get; set; } = string.Empty;

    [JsonPropertyName("data")]
    [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)]
    public T? Data { get; set; }

    [JsonPropertyName("errors")]
    [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)]
    public List<ApiErrorDetail>? Errors { get; set; }

    [JsonPropertyName("timestamp")]
    public string Timestamp { get; set; } = DateTimeOffset.UtcNow.ToString("yyyy-MM-ddTHH:mm:ssZ");

    public static ApiEnvelope<T> Ok(string code, string message, T data)
    {
        return new ApiEnvelope<T>
        {
            Success = true,
            Code = code,
            Message = message,
            Data = data,
            Timestamp = DateTimeOffset.UtcNow.ToString("yyyy-MM-ddTHH:mm:ssZ")
        };
    }

    public static ApiEnvelope<T> Fail(string code, string message, List<ApiErrorDetail>? errors = null)
    {
        return new ApiEnvelope<T>
        {
            Success = false,
            Code = code,
            Message = message,
            Errors = errors ?? new List<ApiErrorDetail>(),
            Timestamp = DateTimeOffset.UtcNow.ToString("yyyy-MM-ddTHH:mm:ssZ")
        };
    }
}

/// <summary>
/// Field-level error detail inside error responses.
/// </summary>
public class ApiErrorDetail
{
    [JsonPropertyName("field")]
    public string Field { get; set; } = string.Empty;

    [JsonPropertyName("detail")]
    public string Detail { get; set; } = string.Empty;
}
