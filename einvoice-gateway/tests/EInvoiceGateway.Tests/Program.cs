using EInvoiceGateway.Tests;

var tests = new List<(string Name, Func<Task> Run)>
{
    ("TC-028: SignSampleSupplierXml & VerifyAndParseSupplierInvoice round-trip", XmlSigningServiceTests.TestValidSupplierXmlRoundTripAsync),
    ("TC-029: Tampered <DGia> fails XMLDSig verification", XmlSigningServiceTests.TestTamperedSupplierXmlFailsAsync),
    ("TC-030: Unsigned XML without <Signature> fails verification", XmlSigningServiceTests.TestUnsignedSupplierXmlFailsAsync),
    ("TC-031: XSW non-root Reference URI & malformed XML fail safely", XmlSigningServiceTests.TestXswAndMalformedXmlFailAsync),
    ("TC-024: IssueAndSignTuitionInvoiceAsync signs Circular 78 XML to disk", XmlSigningServiceTests.TestIssueAndSignTuitionInvoiceAsync),
    ("TC-025: IssueTuitionInvoice replays cached response with HTTP 200", EInvoiceControllerValidationTests.TestTuitionIdempotentReplayAsync),
    ("TC-026: IssueTuitionInvoice rejects negative total_amount & zero quantity (BUG-007)", EInvoiceControllerValidationTests.TestTuitionNumericValidationAsync),
    ("TC-027: InternalApiKeyMiddleware rejects missing/wrong X-Internal-Api-Key with 401", EInvoiceControllerValidationTests.TestInternalApiKeyMiddlewareAsync),
};

var passed = 0;
foreach (var (name, run) in tests)
{
    await run();
    passed++;
    Console.WriteLine($"[PASS] {name}");
}

Console.WriteLine($"\nAll {passed}/{tests.Count} EInvoiceGateway .NET 8 tests passed.");
