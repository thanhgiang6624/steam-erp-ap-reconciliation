using System.Globalization;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Security.Cryptography.Xml;
using System.Text;
using System.Xml;
using EInvoiceGateway.Models;

namespace EInvoiceGateway.Services;

/// <summary>
/// Handles Circular 78 XML generation, XMLDSig signing, and incoming supplier XML signature verification.
/// </summary>
public class XmlSigningService
{
    private readonly CertificateProvider _certificateProvider;
    private readonly IConfiguration _configuration;
    private readonly ILogger<XmlSigningService> _logger;

    public XmlSigningService(
        CertificateProvider certificateProvider,
        IConfiguration configuration,
        ILogger<XmlSigningService> logger)
    {
        _certificateProvider = certificateProvider;
        _configuration = configuration;
        _logger = logger;
    }

    /// <summary>
    /// Builds a Circular 78 XML invoice for tuition, signs it with XMLDSig, and saves it to disk.
    /// </summary>
    public async Task<TuitionInvoiceIssuedResponse> IssueAndSignTuitionInvoiceAsync(
        TuitionInvoiceIssueRequest request,
        long sequenceNumber,
        CancellationToken cancellationToken = default)
    {
        var cert = _certificateProvider.GetSigningCertificate();
        var issueDate = request.IssueDate ?? DateTimeOffset.UtcNow;
        var signedAt = DateTimeOffset.UtcNow;

        var template = _configuration["InvoiceTemplate"] ?? "1C26TAA";
        var khms = template.Length > 1 ? template[..1] : "1";
        var khh = template.Length > 1 ? template[1..] : template;

        var invoiceNumber = sequenceNumber.ToString("D7", CultureInfo.InvariantCulture);
        var lookupCode = $"TRACUU-{Guid.NewGuid().ToString("N")[..8].ToUpperInvariant()}";

        var sellerTaxCode = _configuration["EINVOICE_SELLER_TAX_CODE"]
            ?? _configuration["SellerTaxCode"]
            ?? "0109991111";
        var sellerName = _configuration["SellerCompanyName"] ?? "Hệ thống Đào tạo Công nghệ STEAM Việt Nam";
        var sellerAddress = _configuration["SellerAddress"] ?? "Thanh Xuân, Hà Nội";

        var doc = BuildTuitionCircular78Xml(
            request,
            issueDate,
            khms,
            khh,
            invoiceNumber,
            lookupCode,
            sellerTaxCode,
            sellerName,
            sellerAddress);

        SignXmlDocument(doc, cert);

        var basePath = _configuration["InvoiceStorage:BasePath"] ?? "/invoices/out";
        var yearPart = signedAt.ToString("yyyy", CultureInfo.InvariantCulture);
        var monthPart = signedAt.ToString("MM", CultureInfo.InvariantCulture);
        var fileName = $"{invoiceNumber}_signed.xml";

        var directoryPath = Path.Combine(basePath, yearPart, monthPart);
        Directory.CreateDirectory(directoryPath);
        var fullFilePath = Path.Combine(directoryPath, fileName);

        await File.WriteAllTextAsync(fullFilePath, doc.OuterXml, Encoding.UTF8, cancellationToken);

        var storagePath = $"{basePath.TrimEnd('/')}/{yearPart}/{monthPart}/{fileName}";

        _logger.LogInformation(
            "Issued and signed tuition e-invoice {InvoiceNumber} for order {OrderName} at {Path}",
            invoiceNumber,
            request.OrderName,
            storagePath);

        return new TuitionInvoiceIssuedResponse
        {
            InvoiceTemplate = template,
            InvoiceNumber = invoiceNumber,
            LookupCode = lookupCode,
            SignedAt = signedAt.ToString("yyyy-MM-ddTHH:mm:ssZ", CultureInfo.InvariantCulture),
            SignatureSerial = cert.SerialNumber,
            XmlStoragePath = storagePath
        };
    }

    /// <summary>
    /// Verifies the embedded XMLDSig signature of an incoming supplier invoice XML and extracts normalized DTO data.
    /// </summary>
    public (bool IsValid, string? ErrorDetail, SupplierInvoicePayload? Payload) VerifyAndParseSupplierInvoice(
        byte[] rawXmlBytes)
    {
        var hashBytes = SHA256.HashData(rawXmlBytes);
        var rawXmlHash = $"sha256:{Convert.ToHexString(hashBytes).ToLowerInvariant()}";

        var xmlContent = DecodeUtf8WithoutBom(rawXmlBytes);
        var doc = new XmlDocument { PreserveWhitespace = true };

        try
        {
            doc.LoadXml(xmlContent);
        }
        catch (XmlException ex)
        {
            _logger.LogWarning(ex, "Malformed supplier XML payload");
            return (false, $"Malformed XML document: {ex.Message}", null);
        }

        var signatureNodes = doc.GetElementsByTagName("Signature", SignedXml.XmlDsigNamespaceUrl);
        if (signatureNodes.Count == 0)
        {
            return (false, "Missing XMLDSig <Signature> element.", null);
        }

        var signedXml = new SignedXml(doc);
        try
        {
            signedXml.LoadXml((XmlElement)signatureNodes[0]!);
        }
        catch (Exception ex) when (ex is CryptographicException or XmlException)
        {
            return (false, $"Invalid XMLDSig <Signature> structure: {ex.Message}", null);
        }

        if (!HasWholeDocumentReference(signedXml))
        {
            return (false, "XMLDSig signature does not cover the root invoice document.", null);
        }

        var embeddedCert = ExtractEmbeddedCertificate(signedXml);
        if (embeddedCert is null)
        {
            return (false, "Missing embedded X509 certificate in <KeyInfo>.", null);
        }

        bool signatureValid;
        try
        {
            signatureValid = signedXml.CheckSignature(embeddedCert, verifySignatureOnly: true);
        }
        catch (CryptographicException ex)
        {
            _logger.LogWarning(ex, "Cryptographic failure during XMLDSig verification");
            return (false, $"Cryptographic verification failed: {ex.Message}", null);
        }

        if (!signatureValid)
        {
            return (false, "XMLDSig signature digest or cryptographic signature is invalid (document may have been tampered).", null);
        }

        var payload = ParseCircular78SupplierPayload(doc, embeddedCert, rawXmlHash);
        return (true, null, payload);
    }

    /// <summary>
    /// Signs raw supplier XML using the gateway's in-memory certificate (for E2E testing).
    /// </summary>
    public string SignSampleSupplierXml(string rawXml)
    {
        var doc = new XmlDocument { PreserveWhitespace = true };
        doc.LoadXml(rawXml);

        // Strip any existing Signature nodes before re-signing cleanly
        var existingSignatures = doc.GetElementsByTagName("Signature", SignedXml.XmlDsigNamespaceUrl);
        for (var i = existingSignatures.Count - 1; i >= 0; i--)
        {
            var sigNode = existingSignatures[i];
            sigNode?.ParentNode?.RemoveChild(sigNode);
        }

        var cert = _certificateProvider.GetSigningCertificate();
        SignXmlDocument(doc, cert);
        return doc.OuterXml;
    }

    private static XmlDocument BuildTuitionCircular78Xml(
        TuitionInvoiceIssueRequest request,
        DateTimeOffset issueDate,
        string khms,
        string khh,
        string invoiceNumber,
        string lookupCode,
        string sellerTaxCode,
        string sellerName,
        string sellerAddress)
    {
        var doc = new XmlDocument { PreserveWhitespace = true };
        var declaration = doc.CreateXmlDeclaration("1.0", "UTF-8", null);
        doc.AppendChild(declaration);

        var root = doc.CreateElement("HDon");
        doc.AppendChild(root);

        var dlHDon = doc.CreateElement("DLHDon");
        dlHDon.SetAttribute("Id", $"HDon_{invoiceNumber}");
        root.AppendChild(dlHDon);

        var ttChung = doc.CreateElement("TTChung");
        dlHDon.AppendChild(ttChung);
        AppendElement(doc, ttChung, "PBan", "2.0.1");
        AppendElement(doc, ttChung, "THDon", "Hóa đơn giá trị gia tăng");
        AppendElement(doc, ttChung, "KHMSHDon", khms);
        AppendElement(doc, ttChung, "KHHDon", khh);
        AppendElement(doc, ttChung, "SHDon", invoiceNumber);
        AppendElement(doc, ttChung, "NLap", issueDate.ToString("yyyy-MM-dd", CultureInfo.InvariantCulture));
        AppendElement(doc, ttChung, "DVTTe", string.IsNullOrWhiteSpace(request.Currency) ? "VND" : request.Currency);
        AppendElement(doc, ttChung, "TGia", "1");

        var ttKhac = doc.CreateElement("TTKhac");
        ttChung.AppendChild(ttKhac);
        AppendCustomField(doc, ttKhac, "OrderName", request.OrderName);
        AppendCustomField(doc, ttKhac, "LookupCode", lookupCode);

        var ndHDon = doc.CreateElement("NDHDon");
        dlHDon.AppendChild(ndHDon);

        var nBan = doc.CreateElement("NBan");
        ndHDon.AppendChild(nBan);
        AppendElement(doc, nBan, "Ten", sellerName);
        AppendElement(doc, nBan, "MST", sellerTaxCode);
        AppendElement(doc, nBan, "DChi", sellerAddress);

        var nMua = doc.CreateElement("NMua");
        ndHDon.AppendChild(nMua);
        AppendElement(doc, nMua, "Ten", request.Buyer.BuyerName);
        AppendElement(doc, nMua, "HVTNMHang", request.Buyer.StudentName);
        AppendElement(doc, nMua, "MST", request.Buyer.TaxCode ?? string.Empty);
        AppendElement(doc, nMua, "DChi", request.Buyer.Address ?? string.Empty);
        AppendElement(doc, nMua, "DCTDTu", request.Buyer.Email ?? string.Empty);

        var dsHHDVu = doc.CreateElement("DSHHDVu");
        ndHDon.AppendChild(dsHHDVu);

        decimal totalBeforeTax = 0m;
        decimal totalTax = 0m;

        foreach (var item in request.Items)
        {
            var hh = doc.CreateElement("HHDVu");
            dsHHDVu.AppendChild(hh);

            var lineBeforeTax = item.LineTotal > 0 ? item.LineTotal : item.Quantity * item.UnitPrice;
            var lineTax = Math.Round(lineBeforeTax * item.VatRate / 100m, 0, MidpointRounding.AwayFromZero);
            totalBeforeTax += lineBeforeTax;
            totalTax += lineTax;

            AppendElement(doc, hh, "STT", item.LineNo.ToString(CultureInfo.InvariantCulture));
            AppendElement(doc, hh, "MHHDVu", item.ItemCode);
            AppendElement(doc, hh, "THHDVu", item.ItemName);
            AppendElement(doc, hh, "DVTinh", item.Unit);
            AppendElement(doc, hh, "SLuong", item.Quantity.ToString(CultureInfo.InvariantCulture));
            AppendElement(doc, hh, "DGia", item.UnitPrice.ToString(CultureInfo.InvariantCulture));
            AppendElement(doc, hh, "TSuat", $"{item.VatRate.ToString(CultureInfo.InvariantCulture)}%");
            AppendElement(doc, hh, "ThTien", lineBeforeTax.ToString(CultureInfo.InvariantCulture));
        }

        var grandTotal = request.TotalAmount > 0 ? request.TotalAmount : totalBeforeTax + totalTax;

        var tToan = doc.CreateElement("TToan");
        ndHDon.AppendChild(tToan);
        AppendElement(doc, tToan, "TgTCThue", totalBeforeTax.ToString(CultureInfo.InvariantCulture));
        AppendElement(doc, tToan, "TgTThue", totalTax.ToString(CultureInfo.InvariantCulture));
        AppendElement(doc, tToan, "TgTTTBSo", grandTotal.ToString(CultureInfo.InvariantCulture));

        var dsCks = doc.CreateElement("DSCKS");
        var cksNBan = doc.CreateElement("NBan");
        dsCks.AppendChild(cksNBan);
        root.AppendChild(dsCks);

        return doc;
    }

    private static void SignXmlDocument(XmlDocument doc, X509Certificate2 cert)
    {
        var rsaKey = cert.GetRSAPrivateKey()
            ?? throw new InvalidOperationException("Signing certificate does not contain an RSA private key.");

        var signedXml = new SignedXml(doc)
        {
            SigningKey = rsaKey
        };

        var reference = new Reference { Uri = string.Empty };
        reference.AddTransform(new XmlDsigEnvelopedSignatureTransform());
        reference.AddTransform(new XmlDsigC14NTransform());
        signedXml.AddReference(reference);

        var keyInfo = new KeyInfo();
        keyInfo.AddClause(new KeyInfoX509Data(cert));
        signedXml.KeyInfo = keyInfo;

        signedXml.ComputeSignature();
        var xmlDigitalSignature = signedXml.GetXml();

        var cksSellerNode = doc.SelectSingleNode("/HDon/DSCKS/NBan");
        if (cksSellerNode is not null)
        {
            cksSellerNode.AppendChild(doc.ImportNode(xmlDigitalSignature, true));
        }
        else
        {
            doc.DocumentElement?.AppendChild(doc.ImportNode(xmlDigitalSignature, true));
        }
    }

    private static bool HasWholeDocumentReference(SignedXml signedXml)
    {
        if (signedXml.SignedInfo?.References is null || signedXml.SignedInfo.References.Count == 0)
        {
            return false;
        }

        foreach (Reference reference in signedXml.SignedInfo.References)
        {
            if (string.IsNullOrEmpty(reference.Uri) || reference.Uri.StartsWith("#HDon", StringComparison.Ordinal))
            {
                return true;
            }
        }

        return false;
    }

    private static X509Certificate2? ExtractEmbeddedCertificate(SignedXml signedXml)
    {
        if (signedXml.KeyInfo is null)
        {
            return null;
        }

        foreach (var clause in signedXml.KeyInfo)
        {
            if (clause is KeyInfoX509Data x509Data && x509Data.Certificates is { Count: > 0 })
            {
                return x509Data.Certificates[0] as X509Certificate2;
            }
        }

        return null;
    }

    private static SupplierInvoicePayload ParseCircular78SupplierPayload(
        XmlDocument doc,
        X509Certificate2 embeddedCert,
        string rawXmlHash)
    {
        var khms = GetNodeText(doc, "//TTChung/KHMSHDon");
        var khh = GetNodeText(doc, "//TTChung/KHHDon");
        var template = !string.IsNullOrEmpty(khms) || !string.IsNullOrEmpty(khh)
            ? $"{khms}{khh}"
            : GetNodeText(doc, "//TTChung/InvoiceTemplate");

        var invoiceNumber = GetNodeText(doc, "//TTChung/SHDon");
        var invoiceDate = GetNodeText(doc, "//TTChung/NLap");

        var poReference = GetCustomField(doc, "POReference");
        if (string.IsNullOrWhiteSpace(poReference))
        {
            poReference = GetNodeText(doc, "//TTChung/POReference");
        }
        if (string.IsNullOrWhiteSpace(poReference))
        {
            poReference = GetNodeText(doc, "//TTChung/SoPO");
        }

        var invoiceUuid = GetCustomField(doc, "InvoiceUuid");
        if (string.IsNullOrWhiteSpace(invoiceUuid))
        {
            invoiceUuid = GetNodeText(doc, "//TTChung/InvoiceUuid");
        }
        if (string.IsNullOrWhiteSpace(invoiceUuid))
        {
            var dlId = doc.SelectSingleNode("//DLHDon")?.Attributes?["Id"]?.Value;
            invoiceUuid = !string.IsNullOrWhiteSpace(dlId)
                ? dlId
                : $"INV-XML-{DateTimeOffset.UtcNow:yyyyMMdd}-{invoiceNumber}";
        }

        var sellerTaxCode = GetNodeText(doc, "//NDHDon/NBan/MST");
        var sellerName = GetNodeText(doc, "//NDHDon/NBan/Ten");
        var buyerTaxCode = GetNodeText(doc, "//NDHDon/NMua/MST");
        var buyerName = GetNodeText(doc, "//NDHDon/NMua/Ten");

        var items = new List<SupplierInvoiceItemDto>();
        var itemNodes = doc.SelectNodes("//NDHDon/DSHHDVu/HHDVu");
        if (itemNodes is not null)
        {
            var index = 1;
            foreach (XmlNode itemNode in itemNodes)
            {
                var lineNo = ParseInt(GetChildText(itemNode, "STT"), index);
                var qty = ParseDecimal(GetChildText(itemNode, "SLuong"));
                var unitPrice = ParseDecimal(GetChildText(itemNode, "DGia"));
                var vatRate = ParseVatRate(GetChildText(itemNode, "TSuat"));
                var amountBeforeTax = ParseDecimal(GetChildText(itemNode, "ThTien"));
                if (amountBeforeTax == 0m && qty > 0m && unitPrice > 0m)
                {
                    amountBeforeTax = qty * unitPrice;
                }

                var taxAmount = ParseDecimal(GetChildText(itemNode, "TThue"));
                if (taxAmount == 0m && vatRate > 0m)
                {
                    taxAmount = Math.Round(amountBeforeTax * vatRate / 100m, 0, MidpointRounding.AwayFromZero);
                }

                var totalAmount = ParseDecimal(GetChildText(itemNode, "TgTien"));
                if (totalAmount == 0m)
                {
                    totalAmount = amountBeforeTax + taxAmount;
                }

                items.Add(new SupplierInvoiceItemDto
                {
                    LineNo = lineNo,
                    ProductCode = GetChildText(itemNode, "MHHDVu"),
                    ProductName = GetChildText(itemNode, "THHDVu"),
                    Quantity = qty,
                    UnitPrice = unitPrice,
                    VatRate = vatRate,
                    AmountBeforeTax = amountBeforeTax,
                    TaxAmount = taxAmount,
                    TotalAmount = totalAmount
                });

                index++;
            }
        }

        var grandBeforeTax = ParseDecimal(GetNodeText(doc, "//NDHDon/TToan/TgTCThue"));
        if (grandBeforeTax == 0m && items.Count > 0)
        {
            grandBeforeTax = items.Sum(i => i.AmountBeforeTax);
        }

        var grandTax = ParseDecimal(GetNodeText(doc, "//NDHDon/TToan/TgTThue"));
        if (grandTax == 0m && items.Count > 0)
        {
            grandTax = items.Sum(i => i.TaxAmount);
        }

        var grandTotal = ParseDecimal(GetNodeText(doc, "//NDHDon/TToan/TgTTTBSo"));
        if (grandTotal == 0m)
        {
            grandTotal = grandBeforeTax + grandTax;
        }

        var signedTimestamp = GetNodeText(doc, "//DSCKS/NBan/NgayKy");
        if (string.IsNullOrWhiteSpace(signedTimestamp))
        {
            signedTimestamp = DateTimeOffset.UtcNow.ToString("yyyy-MM-ddTHH:mm:ssZ", CultureInfo.InvariantCulture);
        }

        return new SupplierInvoicePayload
        {
            InvoiceUuid = invoiceUuid,
            InvoiceTemplate = template,
            InvoiceNumber = invoiceNumber,
            InvoiceDate = invoiceDate,
            PoReference = poReference,
            Seller = new PartyInfoDto
            {
                TaxCode = sellerTaxCode,
                CompanyName = sellerName
            },
            Buyer = new PartyInfoDto
            {
                TaxCode = buyerTaxCode,
                CompanyName = buyerName
            },
            SignatureVerification = new SignatureVerificationDto
            {
                IsValid = true,
                CertificateSerial = embeddedCert.SerialNumber,
                SignedTimestamp = signedTimestamp
            },
            Items = items,
            GrandTotalBeforeTax = grandBeforeTax,
            GrandTotalTax = grandTax,
            GrandTotalAmount = grandTotal,
            RawXmlHash = rawXmlHash
        };
    }

    private static string DecodeUtf8WithoutBom(byte[] bytes)
    {
        if (bytes.Length >= 3 && bytes[0] == 0xEF && bytes[1] == 0xBB && bytes[2] == 0xBF)
        {
            return Encoding.UTF8.GetString(bytes, 3, bytes.Length - 3);
        }
        return Encoding.UTF8.GetString(bytes);
    }

    private static void AppendElement(XmlDocument doc, XmlNode parent, string name, string value)
    {
        var element = doc.CreateElement(name);
        element.InnerText = value;
        parent.AppendChild(element);
    }

    private static void AppendCustomField(XmlDocument doc, XmlNode ttKhac, string fieldName, string fieldValue)
    {
        var ttin = doc.CreateElement("TTin");
        AppendElement(doc, ttin, "TTruong", fieldName);
        AppendElement(doc, ttin, "KDLieu", "string");
        AppendElement(doc, ttin, "DLieu", fieldValue);
        ttKhac.AppendChild(ttin);
    }

    private static string GetNodeText(XmlDocument doc, string xpath)
    {
        return doc.SelectSingleNode(xpath)?.InnerText.Trim() ?? string.Empty;
    }

    private static string GetChildText(XmlNode parent, string childName)
    {
        return parent.SelectSingleNode(childName)?.InnerText.Trim() ?? string.Empty;
    }

    private static string GetCustomField(XmlDocument doc, string fieldName)
    {
        var nodes = doc.SelectNodes("//TTKhac/TTin");
        if (nodes is null)
        {
            return string.Empty;
        }

        foreach (XmlNode node in nodes)
        {
            var key = GetChildText(node, "TTruong");
            if (string.Equals(key, fieldName, StringComparison.OrdinalIgnoreCase))
            {
                return GetChildText(node, "DLieu");
            }
        }

        return string.Empty;
    }

    private static int ParseInt(string raw, int fallback)
    {
        return int.TryParse(raw, NumberStyles.Integer, CultureInfo.InvariantCulture, out var parsed)
            ? parsed
            : fallback;
    }

    private static decimal ParseDecimal(string raw)
    {
        if (string.IsNullOrWhiteSpace(raw))
        {
            return 0m;
        }
        return decimal.TryParse(raw.Trim(), NumberStyles.Number, CultureInfo.InvariantCulture, out var parsed)
            ? parsed
            : 0m;
    }

    private static decimal ParseVatRate(string raw)
    {
        if (string.IsNullOrWhiteSpace(raw))
        {
            return 0m;
        }
        var cleaned = raw.Replace("%", string.Empty, StringComparison.Ordinal).Trim();
        return decimal.TryParse(cleaned, NumberStyles.Number, CultureInfo.InvariantCulture, out var parsed)
            ? parsed
            : 0m;
    }
}
