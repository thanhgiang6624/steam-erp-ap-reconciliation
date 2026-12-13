using System.Text;
using System.Text.Json;
using EInvoiceGateway.Models;
using RabbitMQ.Client;

namespace EInvoiceGateway.Services;

/// <summary>
/// Declares the AP reconciliation RabbitMQ topology and publishes verified supplier invoice events.
/// </summary>
public class RabbitMqPublisherService : IDisposable
{
    public const string FinanceExchange = "erp.finance.exchange";
    public const string DeadLetterExchange = "erp.finance.dlx";
    public const string ReconciliationQueue = "ap.reconciliation.invoice.queue";
    public const string DeadLetterQueue = "ap.reconciliation.invoice.dlq";
    public const string VerifiedRoutingKey = "invoice.supplier.verified";
    public const string FailedRoutingKey = "invoice.supplier.failed";

    private readonly IConfiguration _configuration;
    private readonly ILogger<RabbitMqPublisherService> _logger;
    private readonly object _lock = new();
    private IConnection? _connection;
    private bool _topologyDeclared;

    public RabbitMqPublisherService(IConfiguration configuration, ILogger<RabbitMqPublisherService> logger)
    {
        _configuration = configuration;
        _logger = logger;
    }

    public void PublishSupplierInvoiceVerified(SupplierInvoiceEvent invoiceEvent)
    {
        lock (_lock)
        {
            EnsureConnectionAndTopology();

            using var channel = _connection!.CreateModel();
            if (!_topologyDeclared)
            {
                DeclareTopology(channel);
                _topologyDeclared = true;
            }

            var json = JsonSerializer.Serialize(invoiceEvent);
            var body = Encoding.UTF8.GetBytes(json);

            var props = channel.CreateBasicProperties();
            props.Persistent = true;
            props.ContentType = "application/json";
            props.ContentEncoding = "utf-8";
            props.MessageId = invoiceEvent.EventId;
            props.Type = invoiceEvent.EventType;

            channel.BasicPublish(
                exchange: FinanceExchange,
                routingKey: VerifiedRoutingKey,
                mandatory: false,
                basicProperties: props,
                body: body);

            _logger.LogInformation(
                "Published RabbitMQ event {EventId} ({RoutingKey}) for invoice {InvoiceUuid} / PO {PoReference}",
                invoiceEvent.EventId,
                VerifiedRoutingKey,
                invoiceEvent.Payload.InvoiceUuid,
                invoiceEvent.Payload.PoReference);
        }
    }

    private void EnsureConnectionAndTopology()
    {
        if (_connection is { IsOpen: true })
        {
            return;
        }

        _connection?.Dispose();
        _topologyDeclared = false;

        var host = _configuration["RabbitMQ:Host"] ?? _configuration["RABBITMQ_HOST"] ?? "localhost";
        var portStr = _configuration["RabbitMQ:Port"] ?? _configuration["RABBITMQ_PORT"] ?? "5672";
        var port = int.TryParse(portStr, out var parsedPort) ? parsedPort : 5672;
        var user = _configuration["RabbitMQ:User"] ?? _configuration["RABBITMQ_USER"] ?? "erp_mq";
        var password = _configuration["RabbitMQ:Password"] ?? _configuration["RABBITMQ_PASSWORD"] ?? string.Empty;

        var factory = new ConnectionFactory
        {
            HostName = host,
            Port = port,
            UserName = user,
            Password = password,
            AutomaticRecoveryEnabled = true
        };

        _connection = factory.CreateConnection();
        using var channel = _connection.CreateModel();
        DeclareTopology(channel);
        _topologyDeclared = true;
    }

    private static void DeclareTopology(IModel channel)
    {
        channel.ExchangeDeclare(
            exchange: FinanceExchange,
            type: ExchangeType.Topic,
            durable: true,
            autoDelete: false);

        channel.ExchangeDeclare(
            exchange: DeadLetterExchange,
            type: ExchangeType.Direct,
            durable: true,
            autoDelete: false);

        channel.QueueDeclare(
            queue: DeadLetterQueue,
            durable: true,
            exclusive: false,
            autoDelete: false);

        channel.QueueBind(
            queue: DeadLetterQueue,
            exchange: DeadLetterExchange,
            routingKey: FailedRoutingKey);

        var queueArgs = new Dictionary<string, object>
        {
            { "x-dead-letter-exchange", DeadLetterExchange },
            { "x-dead-letter-routing-key", FailedRoutingKey }
        };

        channel.QueueDeclare(
            queue: ReconciliationQueue,
            durable: true,
            exclusive: false,
            autoDelete: false,
            arguments: queueArgs);

        channel.QueueBind(
            queue: ReconciliationQueue,
            exchange: FinanceExchange,
            routingKey: VerifiedRoutingKey);
    }

    public void Dispose()
    {
        lock (_lock)
        {
            _connection?.Dispose();
        }
    }
}
