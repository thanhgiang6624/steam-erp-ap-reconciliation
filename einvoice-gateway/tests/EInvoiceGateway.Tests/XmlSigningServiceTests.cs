using System.Text;
using System.Xml;
using EInvoiceGateway.Models;
using EInvoiceGateway.Services;
using Microsoft.Extensions.Configuration;
using Microsoft.Extensions.Logging.Abstractions;

namespace EInvoiceGateway.Tests;

public static class XmlSigningServiceTests
{
    private const string SampleUnsignedXml = """
        <?xml version="1.0" encoding="UTF-8"?>
        <HDon>
          <DLHDon Id="HDon_0000842">
            <TTChung>
              <KHMSHDon>1</KHMSHDon>
              <KHHDon>C26TBB</KHHDon>
              <SHDon>0000842</SHDon>
              <NLap>2026-12-11</NLap>
              <TTKhac>
                <TTin><TTruong>POReference</TTruong><KDLieu>string</KDLieu><DLieu>PO-2026-0031</DLieu></TTin>
                <TTin><TTruong>InvoiceUuid</TTruong><KDLieu>string</KDLieu><DLieu>INV-XML-2026-88412</DLieu></TTin>
              </TTKhac>
            </TTChung>
            <NDHDon>
              <NBan><Ten>Công ty Thiết bị Việt</Ten><MST>0108889999</MST></NBan>
              <NMua><Ten>STEAM Việt Nam</Ten><MST>0109991111</MST></NMua>
              <DSHHDVu>
                <HHDVu>
                  <STT>1</STT>
                  <MHHDVu>KIT-SPIKE-PRIME</MHHDVu>
                  <THHDVu>Bộ Lego Education Spike Prime</THHDVu>
                  <SLuong>10</SLuong>
                  <DGia>11500000</DGia>
                  <TSuat>8%</TSuat>
                  <ThTien>115000000</ThTien>
                </HHDVu>
              </DSHHDVu>
            </NDHDon>
          </DLHDon>
          <DSCKS><NBan /></DSCKS>
        </HDon>
        """;

    private static XmlSigningService CreateService(string? storageBasePath = null)
    {
        var dict = new Dictionary<string, string?>
        {
            ["InvoiceTemplate"] = "1C26TAA",
            ["EINVOICE_SELLER_TAX_CODE"] = "0109991111",
            ["InvoiceStorage:BasePath"] = storageBasePath ?? Path.Combine(Path.GetTempPath(), "einvoice-tests")
        };
        var config = new ConfigurationBuilder().AddInMemoryCollection(dict).Build();
        var certProvider = new CertificateProvider(config, NullLogger<CertificateProvider>.Instance);
        return new XmlSigningService(certProvider, config, NullLogger<XmlSigningService>.Instance);
    }

    private static void AssertTrue(bool condition, string message)
    {
        if (!condition) throw new InvalidOperationException($"Assertion failed: {message}");
    }

    public static Task TestValidSupplierXmlRoundTripAsync()
    {
        var svc = CreateService();
        var signedXml = svc.SignSampleSupplierXml(SampleUnsignedXml);
        var (isValid, err, payload) = svc.VerifyAndParseSupplierInvoice(Encoding.UTF8.GetBytes(signedXml));

        AssertTrue(isValid, $"Expected valid XMLDSig, got error: {err}");
        AssertTrue(payload is not null, "Payload should not be null");
        AssertTrue(payload!.PoReference == "PO-2026-0031", $"Unexpected PO: {payload.PoReference}");
        AssertTrue(payload.Seller.TaxCode == "0108889999", $"Unexpected MST: {payload.Seller.TaxCode}");
        AssertTrue(payload.Items.Count == 1 && payload.Items[0].Quantity == 10m && payload.Items[0].UnitPrice == 11500000m, "Item mismatch");
        AssertTrue(payload.RawXmlHash.StartsWith("sha256:", StringComparison.Ordinal), "Missing sha256 prefix");
        return Task.CompletedTask;
    }

    public static Task TestTamperedSupplierXmlFailsAsync()
    {
        var svc = CreateService();
        var signedXml = svc.SignSampleSupplierXml(SampleUnsignedXml);
        var tampered = signedXml.Replace("<DGia>11500000</DGia>", "<DGia>12500000</DGia>", StringComparison.Ordinal);

        var (isValid, _, payload) = svc.VerifyAndParseSupplierInvoice(Encoding.UTF8.GetBytes(tampered));
        AssertTrue(!isValid && payload is null, "Tampered XML must fail XMLDSig verification");
        return Task.CompletedTask;
    }

    public static Task TestUnsignedSupplierXmlFailsAsync()
    {
        var svc = CreateService();
        var (isValid, err, _) = svc.VerifyAndParseSupplierInvoice(Encoding.UTF8.GetBytes(SampleUnsignedXml));
        AssertTrue(!isValid, "Unsigned XML must fail");
        AssertTrue(err is not null && err.Contains("Missing XMLDSig", StringComparison.OrdinalIgnoreCase), $"Unexpected error: {err}");
        return Task.CompletedTask;
    }

    public static Task TestXswAndMalformedXmlFailAsync()
    {
        var svc = CreateService();
        var (malformedValid, _, _) = svc.VerifyAndParseSupplierInvoice(Encoding.UTF8.GetBytes("<HDon><broken"));
        AssertTrue(!malformedValid, "Malformed XML must return false without throwing");

        var signedXml = svc.SignSampleSupplierXml(SampleUnsignedXml);
        var doc = new XmlDocument { PreserveWhitespace = true };
        doc.LoadXml(signedXml);
        var refNode = doc.GetElementsByTagName("Reference", "http://www.w3.org/2000/09/xmldsig#")[0]!;
        refNode.Attributes!["URI"]!.Value = "#WrappedFakeNode";

        var (xswValid, xswErr, _) = svc.VerifyAndParseSupplierInvoice(Encoding.UTF8.GetBytes(doc.OuterXml));
        AssertTrue(!xswValid, "Non-root Reference URI (XSW pattern) must be rejected");
        AssertTrue(xswErr is not null && xswErr.Contains("root invoice document", StringComparison.OrdinalIgnoreCase), $"Unexpected XSW error: {xswErr}");
        return Task.CompletedTask;
    }

    public static async Task TestIssueAndSignTuitionInvoiceAsync()
    {
        var tempDir = Path.Combine(Path.GetTempPath(), $"einvoice-out-{Guid.NewGuid():N}");
        try
        {
            var svc = CreateService(tempDir);
            var req = new TuitionInvoiceIssueRequest
            {
                IdempotencyKey = "INV-SO-2026-01042",
                OrderName = "SO-2026-01042",
                Buyer = new TuitionBuyerDto
                {
                    BuyerName = "Nguyễn Văn Hùng",
                    StudentName = "Nguyễn Minh Khôi",
                    Address = "Thanh Xuân, Hà Nội",
                    Email = "khoi.nm@example.com"
                },
                Items = new List<TuitionInvoiceItemDto>
                {
                    new()
                    {
                        LineNo = 1,
                        ItemCode = "STEAM-ROBOTICS-101",
                        ItemName = "Khóa học Lập trình Robotics Cơ bản",
                        Unit = "Khóa",
                        Quantity = 1,
                        UnitPrice = 8500000m,
                        VatRate = 0m,
                        LineTotal = 8500000m
                    }
                },
                TotalAmount = 8500000m,
                Currency = "VND"
            };

            var issued = await svc.IssueAndSignTuitionInvoiceAsync(req, 128);
            AssertTrue(issued.InvoiceTemplate == "1C26TAA", "Unexpected template");
            AssertTrue(issued.InvoiceNumber == "0000128", $"Unexpected invoice number: {issued.InvoiceNumber}");
            AssertTrue(issued.LookupCode.StartsWith("TRACUU-", StringComparison.Ordinal), "Unexpected lookup code");
            AssertTrue(File.Exists(issued.XmlStoragePath), $"Signed XML file not found at {issued.XmlStoragePath}");

            var xmlText = await File.ReadAllTextAsync(issued.XmlStoragePath, Encoding.UTF8);
            AssertTrue(xmlText.Contains("<Signature", StringComparison.Ordinal), "Signed XML must contain <Signature>");
        }
        finally
        {
            if (Directory.Exists(tempDir))
            {
                Directory.Delete(tempDir, recursive: true);
            }
        }
    }
}
