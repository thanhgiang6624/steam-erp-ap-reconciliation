using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;

namespace EInvoiceGateway.Services;

/// <summary>
/// Provides an X.509 signing certificate (from configured PFX file or an in-memory RSA-2048 self-signed CA).
/// </summary>
public class CertificateProvider : IDisposable
{
    private readonly X509Certificate2 _certificate;
    private readonly ILogger<CertificateProvider> _logger;

    public CertificateProvider(IConfiguration configuration, ILogger<CertificateProvider> logger)
    {
        _logger = logger;

        var pfxPath = configuration["EINVOICE_CERT_PATH"] ?? configuration["Certificate:PfxPath"];
        var pfxPassword = configuration["EINVOICE_CERT_PASSWORD"] ?? configuration["Certificate:PfxPassword"];

        if (!string.IsNullOrWhiteSpace(pfxPath) && File.Exists(pfxPath))
        {
            _certificate = new X509Certificate2(
                pfxPath,
                pfxPassword,
                X509KeyStorageFlags.Exportable | X509KeyStorageFlags.EphemeralKeySet);
            _logger.LogInformation(
                "Loaded e-invoice signing certificate from PFX. Subject={Subject}, Serial={Serial}",
                _certificate.Subject,
                _certificate.SerialNumber);
        }
        else
        {
            _certificate = CreateInMemorySelfSignedCertificate();
            _logger.LogInformation(
                "Generated in-memory RSA-2048 self-signed certificate. Subject={Subject}, Serial={Serial}",
                _certificate.Subject,
                _certificate.SerialNumber);
        }
    }

    public X509Certificate2 GetSigningCertificate() => _certificate;

    private static X509Certificate2 CreateInMemorySelfSignedCertificate()
    {
        using var rsa = RSA.Create(2048);
        var subject = new X500DistinguishedName("CN=STEAM ERP E-Invoice Test CA, O=STEAM Vietnam, C=VN");
        var request = new CertificateRequest(subject, rsa, HashAlgorithmName.SHA256, RSASignaturePadding.Pkcs1);

        request.CertificateExtensions.Add(
            new X509BasicConstraintsExtension(false, false, 0, false));
        request.CertificateExtensions.Add(
            new X509KeyUsageExtension(
                X509KeyUsageFlags.DigitalSignature | X509KeyUsageFlags.NonRepudiation,
                critical: true));
        request.CertificateExtensions.Add(
            new X509SubjectKeyIdentifierExtension(request.PublicKey, false));

        var notBefore = DateTimeOffset.UtcNow.AddMinutes(-5);
        var notAfter = DateTimeOffset.UtcNow.AddYears(5);

        using var ephemeralCert = request.CreateSelfSigned(notBefore, notAfter);
        var pfxBytes = ephemeralCert.Export(X509ContentType.Pfx);

        return new X509Certificate2(
            pfxBytes,
            (string?)null,
            X509KeyStorageFlags.Exportable);
    }

    public void Dispose()
    {
        _certificate.Dispose();
    }
}
