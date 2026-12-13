using EInvoiceGateway.Middleware;
using EInvoiceGateway.Services;
using Microsoft.OpenApi.Models;

var builder = WebApplication.CreateBuilder(args);

builder.Services.AddControllers();
builder.Services.AddEndpointsApiExplorer();
builder.Services.AddSwaggerGen(options =>
{
    options.SwaggerDoc("v1", new OpenApiInfo
    {
        Title = "STEAM ERP E-Invoice Gateway API",
        Version = "v1",
        Description = "Circular 78 XML signing, XMLDSig verification, and RabbitMQ publisher."
    });

    options.AddSecurityDefinition("InternalApiKey", new OpenApiSecurityScheme
    {
        Name = "X-Internal-Api-Key",
        Type = SecuritySchemeType.ApiKey,
        In = ParameterLocation.Header,
        Description = "Internal service secret header"
    });

    options.AddSecurityRequirement(new OpenApiSecurityRequirement
    {
        {
            new OpenApiSecurityScheme
            {
                Reference = new OpenApiReference
                {
                    Type = ReferenceType.SecurityScheme,
                    Id = "InternalApiKey"
                }
            },
            Array.Empty<string>()
        }
    });
});

builder.Services.AddSingleton<CertificateProvider>();
builder.Services.AddSingleton<RedisIdempotencyService>();
builder.Services.AddSingleton<RabbitMqPublisherService>();
builder.Services.AddSingleton<XmlSigningService>();

var app = builder.Build();

if (app.Environment.IsDevelopment())
{
    app.UseSwagger();
    app.UseSwaggerUI();
}

app.UseMiddleware<InternalApiKeyMiddleware>();
app.MapControllers();

app.Run();
