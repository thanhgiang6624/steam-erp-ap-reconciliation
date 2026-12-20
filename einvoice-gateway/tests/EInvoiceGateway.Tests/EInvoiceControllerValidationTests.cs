using System.Text.Json;
using EInvoiceGateway.Controllers;
using EInvoiceGateway.Middleware;
using EInvoiceGateway.Models;
using EInvoiceGateway.Services;
using Microsoft.AspNetCore.Http;
using Microsoft.AspNetCore.Mvc;
using Microsoft.Extensions.Configuration;
using Microsoft.Extensions.Logging.Abstractions;

namespace EInvoiceGateway.Tests;

public static class EInvoiceControllerValidationTests
{
    private sealed class InMemoryRedisIdempotencyService : RedisIdempotencyService
    {
        private readonly Dictionary<string, string> _cache = new();
        private long _seq = 127;

        public InMemoryRedisIdempotencyService(IConfiguration config)
            : base(config, NullLogger<RedisIdempotencyService>.Instance)
        {
        }

        public override Task<T?> GetCachedResultAsync<T>(string idempotencyKey) where T : default
        {
            if (_cache.TryGetValue(idempotencyKey, out var json))
            {
                return Task.FromResult(JsonSerializer.Deserialize<T>(json));
            }
            return Task.FromResult<T?>(default);
        }

        public override Task StoreResultAsync<T>(string idempotencyKey, T result)
        {
            _cache[idempotencyKey] = JsonSerializer.Serialize(result);
            return Task.CompletedTask;
        }

        public override Task<long> GetNextInvoiceSequenceAsync()
        {
            return Task.FromResult(++_seq);
        }
    }

    private static (EInvoiceController Controller, string TempDir) CreateController()
    {
        var tempDir = Path.Combine(Path.GetTempPath(), $"einvoice-ctrl-{Guid.NewGuid():N}");
        var config = new ConfigurationBuilder()
            .AddInMemoryCollection(new Dictionary<string, string?>
            {
                ["InvoiceTemplate"] = "1C26TAA",
                ["InvoiceStorage:BasePath"] = tempDir
            })
            .Build();

        var certProvider = new CertificateProvider(config, NullLogger<CertificateProvider>.Instance);
        var xmlSvc = new XmlSigningService(certProvider, config, NullLogger<XmlSigningService>.Instance);
        var idempSvc = new InMemoryRedisIdempotencyService(config);
        var rmqSvc = new RabbitMqPublisherService(config, NullLogger<RabbitMqPublisherService>.Instance);

        var controller = new EInvoiceController(
            xmlSvc,
            idempSvc,
            rmqSvc,
            NullLogger<EInvoiceController>.Instance)
        {
            ControllerContext = new ControllerContext
            {
                HttpContext = new DefaultHttpContext()
            }
        };

        return (controller, tempDir);
    }

    private static void AssertTrue(bool condition, string message)
    {
        if (!condition) throw new InvalidOperationException($"Assertion failed: {message}");
    }

    public static async Task TestTuitionIdempotentReplayAsync()
    {
        var (controller, tempDir) = CreateController();
        try
        {
            var req = new TuitionInvoiceIssueRequest
            {
                IdempotencyKey = "INV-SO-2026-01042",
                OrderName = "SO-2026-01042",
                Buyer = new TuitionBuyerDto { BuyerName = "Phụ huynh A", StudentName = "Học viên A" },
                Items = new List<TuitionInvoiceItemDto>
                {
                    new() { LineNo = 1, ItemCode = "STEAM-101", ItemName = "Robotics", Unit = "Khóa", Quantity = 1, UnitPrice = 8500000m, LineTotal = 8500000m }
                },
                TotalAmount = 8500000m
            };

            var firstResult = await controller.IssueTuitionInvoice(req, CancellationToken.None) as ObjectResult;
            AssertTrue(firstResult?.StatusCode == StatusCodes.Status201Created, "First call must return 201 Created");
            var firstEnv = firstResult!.Value as ApiEnvelope<TuitionInvoiceIssuedResponse>;

            var secondResult = await controller.IssueTuitionInvoice(req, CancellationToken.None) as OkObjectResult;
            AssertTrue(secondResult?.StatusCode == StatusCodes.Status200OK, "Replay must return 200 OK");
            var secondEnv = secondResult!.Value as ApiEnvelope<TuitionInvoiceIssuedResponse>;

            AssertTrue(firstEnv!.Data!.InvoiceNumber == secondEnv!.Data?.InvoiceNumber, "Replay must return same invoice_number");
            AssertTrue(firstEnv.Data.LookupCode == secondEnv.Data?.LookupCode, "Replay must return same lookup_code");
        }
        finally
        {
            if (Directory.Exists(tempDir)) Directory.Delete(tempDir, recursive: true);
        }
    }

    public static async Task TestTuitionNumericValidationAsync()
    {
        var (controller, tempDir) = CreateController();
        try
        {
            var invalidReq = new TuitionInvoiceIssueRequest
            {
                IdempotencyKey = "INV-INVALID-01",
                OrderName = "SO-2026-09999",
                Items = new List<TuitionInvoiceItemDto>
                {
                    new() { LineNo = 1, ItemCode = "STEAM-101", ItemName = "Robotics", Unit = "Khóa", Quantity = 0, UnitPrice = 8500000m, LineTotal = 0m }
                },
                TotalAmount = -100m
            };

            var badResult = await controller.IssueTuitionInvoice(invalidReq, CancellationToken.None) as BadRequestObjectResult;
            AssertTrue(badResult?.StatusCode == StatusCodes.Status400BadRequest, "Negative total or zero quantity must return 400");
            var env = badResult!.Value as ApiEnvelope<object>;
            AssertTrue(env?.Code == "ERR_INVALID_INVOICE_PAYLOAD", $"Unexpected error code: {env?.Code}");
            AssertTrue((env?.Errors?.Count ?? 0) >= 2, "Expected errors for both total_amount and items[0].quantity");
        }
        finally
        {
            if (Directory.Exists(tempDir)) Directory.Delete(tempDir, recursive: true);
        }
    }

    public static async Task TestInternalApiKeyMiddlewareAsync()
    {
        var config = new ConfigurationBuilder()
            .AddInMemoryCollection(new Dictionary<string, string?>
            {
                ["INTERNAL_SERVICE_SECRET"] = "secret_2026"
            })
            .Build();

        var nextCalled = false;
        var middleware = new InternalApiKeyMiddleware(
            _ =>
            {
                nextCalled = true;
                return Task.CompletedTask;
            },
            config,
            NullLogger<InternalApiKeyMiddleware>.Instance);

        var ctxMissing = new DefaultHttpContext();
        ctxMissing.Request.Path = "/api/v1/einvoice/tuition/issue";
        ctxMissing.Response.Body = new MemoryStream();
        await middleware.InvokeAsync(ctxMissing);
        AssertTrue(ctxMissing.Response.StatusCode == StatusCodes.Status401Unauthorized && !nextCalled, "Missing key must return 401");

        var ctxWrong = new DefaultHttpContext();
        ctxWrong.Request.Path = "/api/v1/einvoice/tuition/issue";
        ctxWrong.Request.Headers["X-Internal-Api-Key"] = "wrong";
        ctxWrong.Response.Body = new MemoryStream();
        await middleware.InvokeAsync(ctxWrong);
        AssertTrue(ctxWrong.Response.StatusCode == StatusCodes.Status401Unauthorized && !nextCalled, "Wrong key must return 401");

        var ctxValid = new DefaultHttpContext();
        ctxValid.Request.Path = "/api/v1/einvoice/tuition/issue";
        ctxValid.Request.Headers["X-Internal-Api-Key"] = "secret_2026";
        await middleware.InvokeAsync(ctxValid);
        AssertTrue(nextCalled, "Valid key must invoke next middleware");
    }
}
