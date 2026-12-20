using System.Text.Json;
using StackExchange.Redis;

namespace EInvoiceGateway.Services;

/// <summary>
/// Manages idempotency keys in Redis under idempotency:einvoice:{key} to guarantee replay safety.
/// </summary>
public class RedisIdempotencyService : IDisposable
{
    private const string KeyPrefix = "idempotency:einvoice:";
    private const string SequenceKey = "seq:einvoice:tuition";
    private static readonly TimeSpan DefaultTtl = TimeSpan.FromHours(24);

    private readonly IConfiguration _configuration;
    private readonly ILogger<RedisIdempotencyService> _logger;
    private readonly Lazy<ConnectionMultiplexer?> _lazyConnection;
    private long _fallbackSequence = 127;

    public RedisIdempotencyService(IConfiguration configuration, ILogger<RedisIdempotencyService> logger)
    {
        _configuration = configuration;
        _logger = logger;
        _lazyConnection = new Lazy<ConnectionMultiplexer?>(CreateConnection);
    }

    public virtual async Task<T?> GetCachedResultAsync<T>(string idempotencyKey)
    {
        var db = GetDatabase();
        if (db is null)
        {
            return default;
        }

        try
        {
            var value = await db.StringGetAsync($"{KeyPrefix}{idempotencyKey}");
            if (value.IsNullOrEmpty)
            {
                return default;
            }

            return JsonSerializer.Deserialize<T>(value.ToString());
        }
        catch (Exception ex)
        {
            _logger.LogWarning(ex, "Failed to read idempotency key {Key} from Redis", idempotencyKey);
            return default;
        }
    }

    public virtual async Task StoreResultAsync<T>(string idempotencyKey, T result)
    {
        var db = GetDatabase();
        if (db is null)
        {
            return;
        }

        try
        {
            var json = JsonSerializer.Serialize(result);
            await db.StringSetAsync($"{KeyPrefix}{idempotencyKey}", json, DefaultTtl);
        }
        catch (Exception ex)
        {
            _logger.LogWarning(ex, "Failed to store idempotency key {Key} in Redis", idempotencyKey);
        }
    }

    public virtual async Task<long> GetNextInvoiceSequenceAsync()
    {
        var db = GetDatabase();
        if (db is null)
        {
            return Interlocked.Increment(ref _fallbackSequence);
        }

        try
        {
            return await db.StringIncrementAsync(SequenceKey);
        }
        catch (Exception ex)
        {
            _logger.LogWarning(ex, "Failed to increment Redis invoice sequence; using in-memory counter");
            return Interlocked.Increment(ref _fallbackSequence);
        }
    }

    private IDatabase? GetDatabase()
    {
        var mux = _lazyConnection.Value;
        return mux is { IsConnected: true } ? mux.GetDatabase() : null;
    }

    private ConnectionMultiplexer? CreateConnection()
    {
        var connStr = _configuration["Redis:ConnectionString"];
        if (string.IsNullOrWhiteSpace(connStr))
        {
            var host = _configuration["REDIS_HOST"] ?? "localhost";
            var port = _configuration["REDIS_PORT"] ?? "6379";
            var password = _configuration["REDIS_PASSWORD"];
            connStr = string.IsNullOrWhiteSpace(password)
                ? $"{host}:{port}"
                : $"{host}:{port},password={password}";
        }

        try
        {
            var options = ConfigurationOptions.Parse(connStr);
            options.AbortOnConnectFail = false;
            options.ConnectTimeout = 3000;
            return ConnectionMultiplexer.Connect(options);
        }
        catch (Exception ex)
        {
            _logger.LogWarning(ex, "Unable to initialize Redis multiplexer");
            return null;
        }
    }

    public void Dispose()
    {
        if (_lazyConnection.IsValueCreated && _lazyConnection.Value is not null)
        {
            _lazyConnection.Value.Dispose();
        }
    }
}
