#!/usr/bin/env python3
"""
Zero-Dependency Interactive Standalone Demo for Project 3:
Circular 78 E-Invoice XMLDSig Gateway (Service 3A) + RabbitMQ/DLQ +
3-Way AP Reconciliation Engine BR-04 & SHA-256 Hash-Chain Audit (Service 3B).

Uses ONLY Python 3 standard library. No Docker, PostgreSQL, RabbitMQ, or Java required.
Run: python demo/run_demo.py  ->  http://localhost:5080
"""

from __future__ import annotations

import base64
import copy
import datetime as dt
import hashlib
import hmac
import json
import os
import re
import threading
import uuid
import xml.etree.ElementTree as ET
from decimal import Decimal, InvalidOperation, ROUND_HALF_UP
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Any, Dict, List, Optional, Tuple
from urllib.parse import unquote, urlparse

PORT = int(os.environ.get("PORT", "5080"))
DEFAULT_INTERNAL_SECRET = "demo_internal_secret_2026"
DEMO_SIGNING_SECRET = os.environ.get("DEMO_XMLDSIG_KEY", "steam-erp-demo-rsa-hmac-key-2026").encode("utf-8")
DEMO_CERT_SERIAL = "70E627F290F7DEF2"
XMLDSIG_NS = "http://www.w3.org/2000/09/xmldsig#"
GENESIS_HASH = "GENESIS_0000000000000000000000000000000000000000000000000000000000000000"
PRICE_TOLERANCE_RATIO = Decimal("0.005")
TEN_DP = Decimal("0.0000000001")
DEMO_DIR = Path(__file__).resolve().parent
INDEX_HTML_PATH = DEMO_DIR / "index.html"

DEFAULT_SAMPLE_UNSIGNED_XML = """<?xml version="1.0" encoding="UTF-8"?>
<HDon>
  <DLHDon Id="HDon_0000842">
    <TTChung>
      <PBan>2.0.1</PBan>
      <THDon>Hóa đơn giá trị gia tăng</THDon>
      <KHMSHDon>1</KHMSHDon>
      <KHHDon>C26TBB</KHHDon>
      <SHDon>0000842</SHDon>
      <NLap>2026-12-11</NLap>
      <DVTTe>VND</DVTTe>
      <TGia>1</TGia>
      <TTKhac>
        <TTin>
          <TTruong>POReference</TTruong>
          <KDLieu>string</KDLieu>
          <DLieu>PO-2026-0031</DLieu>
        </TTin>
        <TTin>
          <TTruong>InvoiceUuid</TTruong>
          <KDLieu>string</KDLieu>
          <DLieu>INV-XML-2026-88412</DLieu>
        </TTin>
      </TTKhac>
    </TTChung>
    <NDHDon>
      <NBan>
        <Ten>Công ty TNHH Thiết bị Giáo dục Công nghệ Việt</Ten>
        <MST>0108889999</MST>
        <DChi>Cầu Giấy, Hà Nội</DChi>
      </NBan>
      <NMua>
        <Ten>Hệ thống Đào tạo Công nghệ STEAM Việt Nam</Ten>
        <MST>0109991111</MST>
        <DChi>Thanh Xuân, Hà Nội</DChi>
      </NMua>
      <DSHHDVu>
        <HHDVu>
          <STT>1</STT>
          <MHHDVu>KIT-SPIKE-PRIME</MHHDVu>
          <THHDVu>Bộ Lego Education Spike Prime</THHDVu>
          <DVTinh>Bộ</DVTinh>
          <SLuong>10</SLuong>
          <DGia>11500000</DGia>
          <TSuat>8%</TSuat>
          <ThTien>115000000</ThTien>
          <TThue>9200000</TThue>
          <TgTien>124200000</TgTien>
        </HHDVu>
      </DSHHDVu>
      <TToan>
        <TgTCThue>115000000</TgTCThue>
        <TgTThue>9200000</TgTThue>
        <TgTTTBSo>124200000</TgTTTBSo>
      </TToan>
    </NDHDon>
  </DLHDon>
  <DSCKS>
    <NBan>
      <NgayKy>2026-12-11T16:45:00Z</NgayKy>
    </NBan>
  </DSCKS>
</HDon>"""


def utc_now_iso() -> str:
    return dt.datetime.now(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def utc_epoch_ms() -> int:
    return int(dt.datetime.now(dt.timezone.utc).timestamp() * 1000)


def api_ok(code: str, message: str, data: Any = None) -> Dict[str, Any]:
    return {
        "success": True,
        "code": code,
        "message": message,
        "data": data,
        "timestamp": utc_now_iso(),
    }


def api_fail(code: str, message: str, errors: Optional[List[Dict[str, str]]] = None) -> Dict[str, Any]:
    return {
        "success": False,
        "code": code,
        "message": message,
        "errors": errors or [],
        "timestamp": utc_now_iso(),
    }


def normalize_decimal(val: Any) -> str:
    """Mirror Java BigDecimal.stripTrailingZeros().toPlainString() for canonical JSONB hashing."""
    if isinstance(val, Decimal):
        dec = val
    elif isinstance(val, bool):
        raise TypeError("bool is not a Decimal")
    else:
        dec = Decimal(str(val))
    normalized = dec.normalize()
    text = format(normalized, "f")
    if "." in text:
        text = text.rstrip("0").rstrip(".")
    return "0" if text in ("-0", "") else text


def parse_decimal(raw: Any, default: Decimal = Decimal("0")) -> Decimal:
    if raw is None or raw == "":
        return default
    if isinstance(raw, Decimal):
        return raw
    if isinstance(raw, bool):
        raise InvalidOperation("Boolean is not a valid decimal")
    cleaned = str(raw).replace("%", "").replace(",", "").strip()
    if not cleaned:
        return default
    return Decimal(cleaned)


def to_json_number(dec: Decimal) -> int | float:
    text = normalize_decimal(dec)
    return int(text) if "." not in text else float(text)


def normalize_for_canonical_json(value: Any) -> Any:
    if value is None:
        return None
    if isinstance(value, bool):
        return value
    if isinstance(value, dict):
        return {str(k): normalize_for_canonical_json(v) for k, v in sorted(value.items(), key=lambda kv: str(kv[0]))}
    if isinstance(value, list):
        return [normalize_for_canonical_json(item) for item in value]
    if isinstance(value, (Decimal, int, float)):
        return normalize_decimal(value)
    return value


def canonical_json(value: Any) -> str:
    normalized = normalize_for_canonical_json(value)
    return json.dumps(normalized, ensure_ascii=False, separators=(",", ":"), sort_keys=True)


def compute_chain_hash(
    previous_hash: str,
    audit_code: str,
    entity_type: str,
    reference_number: str,
    action: str,
    snapshot_before: Optional[Dict[str, Any]],
    snapshot_after: Optional[Dict[str, Any]],
    created_at_ms: int,
) -> str:
    payload = "|".join(
        [
            previous_hash,
            audit_code,
            entity_type,
            reference_number,
            action,
            canonical_json(snapshot_before or {}),
            canonical_json(snapshot_after or {}),
            str(created_at_ms),
        ]
    )
    digest = hashlib.sha256(payload.encode("utf-8")).hexdigest()
    return f"sha256:{digest}"


def local_tag(tag: str) -> str:
    return tag.split("}", 1)[1] if "}" in tag else tag


def xml_text(root: ET.Element, path: str, default: str = "") -> str:
    node = root.find(path)
    if node is None or node.text is None:
        return default
    return node.text.strip()


def custom_ttkhac(root: ET.Element, field_name: str) -> str:
    for ttin in root.findall(".//TTKhac/TTin"):
        key = xml_text(ttin, "TTruong")
        if key.lower() == field_name.lower():
            return xml_text(ttin, "DLieu")
    return ""


def _canonicalize_xml_node(elem: ET.Element, skip_signature: bool = True) -> str:
    tag = local_tag(elem.tag)
    if skip_signature and tag == "Signature":
        return ""
    attrs = " ".join(f'{k}="{v}"' for k, v in sorted(elem.attrib.items()))
    open_tag = f"<{tag} {attrs}>" if attrs else f"<{tag}>"
    text = (elem.text or "").strip()
    children = "".join(_canonicalize_xml_node(child, skip_signature=skip_signature) for child in elem)
    return f"{open_tag}{text}{children}</{tag}>"


def _compute_xml_digest_b64(target_elem: ET.Element) -> str:
    canon = _canonicalize_xml_node(target_elem, skip_signature=True).encode("utf-8")
    return base64.b64encode(hashlib.sha256(canon).digest()).decode("ascii")


def _compute_demo_sig_b64(reference_uri: str, digest_b64: str) -> str:
    signed_info_canon = f'C14N|HMAC-SHA256|URI={reference_uri}|DIGEST={digest_b64}'.encode("utf-8")
    mac = hmac.new(DEMO_SIGNING_SECRET, signed_info_canon, hashlib.sha256).digest()
    return base64.b64encode(mac).decode("ascii")


def _has_valid_whole_document_ref(uri: str) -> bool:
    """Mirror C# HasWholeDocumentReference (BUG-009): empty URI or #DLHDon / #HDon prefix only."""
    return uri == "" or uri.startswith("#DLHDon") or uri.startswith("#HDon")


def sign_xml_envelope(raw_xml: str, reference_uri: str = "#DLHDon") -> str:
    root = ET.fromstring(raw_xml.lstrip("\ufeff"))
    # Strip any existing Signature nodes first
    for parent in root.iter():
        to_remove = [child for child in list(parent) if local_tag(child.tag) == "Signature"]
        for rem in to_remove:
            parent.remove(rem)

    dl_node = root.find(".//DLHDon")
    target = dl_node if (reference_uri.startswith("#DLHDon") and dl_node is not None) else root
    digest_b64 = _compute_xml_digest_b64(target)
    sig_b64 = _compute_demo_sig_b64(reference_uri, digest_b64)
    demo_cert_b64 = base64.b64encode(f"CN=STEAM ERP E-Invoice Test CA;SERIAL={DEMO_CERT_SERIAL}".encode("utf-8")).decode("ascii")

    sig_xml = (
        f'<Signature xmlns="{XMLDSIG_NS}">'
        f"<SignedInfo>"
        f'<CanonicalizationMethod Algorithm="http://www.w3.org/TR/2001/REC-xml-c14n-20010315" />'
        f'<SignatureMethod Algorithm="urn:steam-erp:demo-hmac-sha256-mirrors-rsa-sha256" />'
        f'<Reference URI="{reference_uri}">'
        f'<DigestMethod Algorithm="http://www.w3.org/2001/04/xmlenc#sha256" />'
        f"<DigestValue>{digest_b64}</DigestValue>"
        f"</Reference>"
        f"</SignedInfo>"
        f"<SignatureValue>{sig_b64}</SignatureValue>"
        f"<KeyInfo><X509Data><X509Certificate>{demo_cert_b64}</X509Certificate></X509Data></KeyInfo>"
        f"</Signature>"
    )
    cks_nban = root.find("./DSCKS/NBan")
    if cks_nban is None:
        dscks = root.find("./DSCKS")
        if dscks is None:
            dscks = ET.SubElement(root, "DSCKS")
        cks_nban = ET.SubElement(dscks, "NBan")
        ET.SubElement(cks_nban, "NgayKy").text = utc_now_iso()

    # Use a temporary placeholder so ElementTree never emits ds: prefixes or mangles <SignatureMethod>/<SignatureValue>
    placeholder = "__STEAM_XMLDSIG_PLACEHOLDER__"
    marker = ET.Element(placeholder)
    cks_nban.append(marker)

    unsigned_str = ET.tostring(root, encoding="unicode")
    marker_patterns = (f"<{placeholder} />", f"<{placeholder}/>", f"<{placeholder}></{placeholder}>")
    for pat in marker_patterns:
        if pat in unsigned_str:
            return '<?xml version="1.0" encoding="UTF-8"?>\n' + unsigned_str.replace(pat, sig_xml, 1)
    return '<?xml version="1.0" encoding="UTF-8"?>\n' + unsigned_str.replace(placeholder, sig_xml, 1)


def verify_and_parse_supplier_xml(raw_bytes: bytes) -> Tuple[bool, Optional[str], Optional[Dict[str, Any]]]:
    raw_xml_hash = "sha256:" + hashlib.sha256(raw_bytes).hexdigest()
    try:
        xml_str = raw_bytes.decode("utf-8-sig")
    except UnicodeDecodeError as ex:
        return False, f"Invalid UTF-8 encoding: {ex}", None

    try:
        root = ET.fromstring(xml_str)
    except ET.ParseError as ex:
        return False, f"Malformed XML document: {ex}", None

    sig_node = None
    for elem in root.iter():
        if local_tag(elem.tag) == "Signature":
            sig_node = elem
            break

    if sig_node is None:
        return False, "Missing XMLDSig <Signature> element.", None

    ref_node = None
    digest_node = None
    sig_val_node = None
    cert_node = None
    for elem in sig_node.iter():
        name = local_tag(elem.tag)
        if name == "Reference" and ref_node is None:
            ref_node = elem
        elif name == "DigestValue" and digest_node is None:
            digest_node = elem
        elif name == "SignatureValue" and sig_val_node is None:
            sig_val_node = elem
        elif name == "X509Certificate" and cert_node is None:
            cert_node = elem

    if ref_node is None:
        return False, "Invalid XMLDSig <Signature>: missing <Reference> element.", None

    ref_uri = ref_node.attrib.get("URI", "")
    if not _has_valid_whole_document_ref(ref_uri):
        return False, f"XMLDSig signature does not cover the root invoice document (URI='{ref_uri}').", None

    if cert_node is None or not (cert_node.text or "").strip():
        return False, "Missing embedded X509 certificate in <KeyInfo>.", None

    if digest_node is None or sig_val_node is None:
        return False, "Invalid XMLDSig <Signature>: missing <DigestValue> or <SignatureValue>.", None

    dl_node = root.find(".//DLHDon")
    target = dl_node if (ref_uri.startswith("#DLHDon") and dl_node is not None) else root
    expected_digest = _compute_xml_digest_b64(target)
    provided_digest = (digest_node.text or "").strip()

    if not hmac.compare_digest(expected_digest, provided_digest):
        return (
            False,
            "XMLDSig signature digest mismatch (document content such as <DGia>, <SLuong>, or <MST> may have been tampered).",
            None,
        )

    expected_sig = _compute_demo_sig_b64(ref_uri, provided_digest)
    provided_sig = (sig_val_node.text or "").strip()
    if not hmac.compare_digest(expected_sig, provided_sig):
        return False, "XMLDSig cryptographic signature is invalid (use sign-sample to generate a trusted demo signature).", None

    # Parse Circular 78 invoice payload
    khms = xml_text(root, ".//TTChung/KHMSHDon")
    khh = xml_text(root, ".//TTChung/KHHDon")
    template = f"{khms}{khh}" or xml_text(root, ".//TTChung/InvoiceTemplate", "1C26TBB")
    invoice_number = xml_text(root, ".//TTChung/SHDon")
    invoice_date = xml_text(root, ".//TTChung/NLap", utc_now_iso()[:10])
    po_ref = custom_ttkhac(root, "POReference") or xml_text(root, ".//TTChung/POReference") or xml_text(root, ".//TTChung/SoPO")
    invoice_uuid = custom_ttkhac(root, "InvoiceUuid") or xml_text(root, ".//TTChung/InvoiceUuid")
    if not invoice_uuid:
        dl_id = dl_node.attrib.get("Id") if dl_node is not None else ""
        invoice_uuid = dl_id or f"INV-XML-{dt.datetime.now(dt.timezone.utc):%Y%m%d}-{invoice_number}"

    seller_tax = xml_text(root, ".//NDHDon/NBan/MST")
    seller_name = xml_text(root, ".//NDHDon/NBan/Ten")
    buyer_tax = xml_text(root, ".//NDHDon/NMua/MST")
    buyer_name = xml_text(root, ".//NDHDon/NMua/Ten")

    items: List[Dict[str, Any]] = []
    for idx, hh in enumerate(root.findall(".//NDHDon/DSHHDVu/HHDVu"), start=1):
        qty = parse_decimal(xml_text(hh, "SLuong", "0"))
        unit_price = parse_decimal(xml_text(hh, "DGia", "0"))
        vat_rate = parse_decimal(xml_text(hh, "TSuat", "0"))
        amt_before = parse_decimal(xml_text(hh, "ThTien", "0"))
        if amt_before == 0 and qty > 0 and unit_price > 0:
            amt_before = qty * unit_price
        tax_amt = parse_decimal(xml_text(hh, "TThue", "0"))
        if tax_amt == 0 and vat_rate > 0:
            tax_amt = (amt_before * vat_rate / Decimal("100")).quantize(Decimal("1"), rounding=ROUND_HALF_UP)
        total_amt = parse_decimal(xml_text(hh, "TgTien", "0"))
        if total_amt == 0:
            total_amt = amt_before + tax_amt

        items.append(
            {
                "line_no": int(xml_text(hh, "STT", str(idx)) or idx),
                "product_code": xml_text(hh, "MHHDVu"),
                "product_name": xml_text(hh, "THHDVu"),
                "quantity": to_json_number(qty),
                "unit_price": to_json_number(unit_price),
                "vat_rate": to_json_number(vat_rate),
                "amount_before_tax": to_json_number(amt_before),
                "tax_amount": to_json_number(tax_amt),
                "total_amount": to_json_number(total_amt),
            }
        )

    grand_before = parse_decimal(xml_text(root, ".//NDHDon/TToan/TgTCThue", "0"))
    if grand_before == 0 and items:
        grand_before = sum((parse_decimal(i["amount_before_tax"]) for i in items), Decimal("0"))
    grand_tax = parse_decimal(xml_text(root, ".//NDHDon/TToan/TgTThue", "0"))
    if grand_tax == 0 and items:
        grand_tax = sum((parse_decimal(i["tax_amount"]) for i in items), Decimal("0"))
    grand_total = parse_decimal(xml_text(root, ".//NDHDon/TToan/TgTTTBSo", "0"))
    if grand_total == 0:
        grand_total = grand_before + grand_tax

    signed_ts = xml_text(root, ".//DSCKS/NBan/NgayKy") or utc_now_iso()
    payload = {
        "invoice_uuid": invoice_uuid,
        "invoice_template": template,
        "invoice_number": invoice_number,
        "invoice_date": invoice_date,
        "po_reference": po_ref,
        "seller": {"tax_code": seller_tax, "company_name": seller_name},
        "buyer": {"tax_code": buyer_tax, "company_name": buyer_name},
        "signature_verification": {
            "is_valid": True,
            "certificate_serial": DEMO_CERT_SERIAL,
            "signed_timestamp": signed_ts,
        },
        "items": items,
        "grand_total_before_tax": to_json_number(grand_before),
        "grand_total_tax": to_json_number(grand_tax),
        "grand_total_amount": to_json_number(grand_total),
        "raw_xml_hash": raw_xml_hash,
    }
    return True, None, payload


def build_tuition_xml(request: Dict[str, Any], invoice_number: str, lookup_code: str, signed_at: str) -> str:
    template = "1C26TAA"
    khms, khh = template[:1], template[1:]
    buyer = request.get("buyer") or {}
    items = request.get("items") or []
    issue_date = str(request.get("issue_date") or utc_now_iso())[:10]
    currency = str(request.get("currency") or "VND")

    root = ET.Element("HDon")
    dl = ET.SubElement(root, "DLHDon", {"Id": f"HDon_{invoice_number}"})
    tt = ET.SubElement(dl, "TTChung")
    for k, v in [
        ("PBan", "2.0.1"),
        ("THDon", "Hóa đơn giá trị gia tăng"),
        ("KHMSHDon", khms),
        ("KHHDon", khh),
        ("SHDon", invoice_number),
        ("NLap", issue_date),
        ("DVTTe", currency),
        ("TGia", "1"),
    ]:
        ET.SubElement(tt, k).text = v

    ttkhac = ET.SubElement(tt, "TTKhac")
    for field_name, field_val in [("OrderName", str(request.get("order_name", ""))), ("LookupCode", lookup_code)]:
        ttin = ET.SubElement(ttkhac, "TTin")
        ET.SubElement(ttin, "TTruong").text = field_name
        ET.SubElement(ttin, "KDLieu").text = "string"
        ET.SubElement(ttin, "DLieu").text = field_val

    nd = ET.SubElement(dl, "NDHDon")
    nban = ET.SubElement(nd, "NBan")
    ET.SubElement(nban, "Ten").text = "Hệ thống Đào tạo Công nghệ STEAM Việt Nam"
    ET.SubElement(nban, "MST").text = "0109991111"
    ET.SubElement(nban, "DChi").text = "Thanh Xuân, Hà Nội"

    nmua = ET.SubElement(nd, "NMua")
    ET.SubElement(nmua, "Ten").text = str(buyer.get("buyer_name", ""))
    ET.SubElement(nmua, "HVTNMHang").text = str(buyer.get("student_name", ""))
    ET.SubElement(nmua, "MST").text = str(buyer.get("tax_code", ""))
    ET.SubElement(nmua, "DChi").text = str(buyer.get("address", ""))
    ET.SubElement(nmua, "DCTDTu").text = str(buyer.get("email", ""))

    dshh = ET.SubElement(nd, "DSHHDVu")
    total_before = Decimal("0")
    total_tax = Decimal("0")
    for idx, item in enumerate(items, start=1):
        qty = parse_decimal(item.get("quantity", 0))
        price = parse_decimal(item.get("unit_price", 0))
        vat = parse_decimal(item.get("vat_rate", 0))
        line_total = parse_decimal(item.get("line_total", 0))
        if line_total <= 0:
            line_total = qty * price
        line_tax = (line_total * vat / Decimal("100")).quantize(Decimal("1"), rounding=ROUND_HALF_UP)
        total_before += line_total
        total_tax += line_tax

        hh = ET.SubElement(dshh, "HHDVu")
        ET.SubElement(hh, "STT").text = str(item.get("line_no", idx))
        ET.SubElement(hh, "MHHDVu").text = str(item.get("item_code", ""))
        ET.SubElement(hh, "THHDVu").text = str(item.get("item_name", ""))
        ET.SubElement(hh, "DVTinh").text = str(item.get("unit", "Khóa"))
        ET.SubElement(hh, "SLuong").text = normalize_decimal(qty)
        ET.SubElement(hh, "DGia").text = normalize_decimal(price)
        ET.SubElement(hh, "TSuat").text = f"{normalize_decimal(vat)}%"
        ET.SubElement(hh, "ThTien").text = normalize_decimal(line_total)

    req_total = parse_decimal(request.get("total_amount", 0))
    grand_total = req_total if req_total > 0 else total_before + total_tax
    ttoan = ET.SubElement(nd, "TToan")
    ET.SubElement(ttoan, "TgTCThue").text = normalize_decimal(total_before)
    ET.SubElement(ttoan, "TgTThue").text = normalize_decimal(total_tax)
    ET.SubElement(ttoan, "TgTTTBSo").text = normalize_decimal(grand_total)

    dscks = ET.SubElement(root, "DSCKS")
    cks_nban = ET.SubElement(dscks, "NBan")
    ET.SubElement(cks_nban, "NgayKy").text = signed_at

    return sign_xml_envelope(ET.tostring(root, encoding="unicode"), reference_uri=f"#HDon_{invoice_number}")


def build_seeded_pos() -> Dict[str, Dict[str, Any]]:
    return {
        "PO-2026-0031": {
            "po_number": "PO-2026-0031",
            "vendor_tax_code": "0108889999",
            "vendor_name": "Công ty TNHH Thiết bị Giáo dục Công nghệ Việt",
            "po_lines": [
                {
                    "product_code": "KIT-SPIKE-PRIME",
                    "product_name": "Bộ Lego Education Spike Prime",
                    "ordered_qty": 10,
                    "po_unit_price": 11500000,
                }
            ],
            "grn_documents": [
                {
                    "grn_number": "WH/IN/00045",
                    "state": "DONE",
                    "received_lines": [{"product_code": "KIT-SPIKE-PRIME", "received_qty": 10}],
                }
            ],
        },
        "PO-2026-0032": {
            "po_number": "PO-2026-0032",
            "vendor_tax_code": "0108889999",
            "vendor_name": "Công ty TNHH Thiết bị Giáo dục Công nghệ Việt",
            "po_lines": [
                {
                    "product_code": "KIT-SPIKE-PRIME",
                    "product_name": "Bộ Lego Education Spike Prime",
                    "ordered_qty": 10,
                    "po_unit_price": 11500000,
                }
            ],
            "grn_documents": [
                {
                    "grn_number": "WH/IN/00046",
                    "state": "DONE",
                    "received_lines": [{"product_code": "KIT-SPIKE-PRIME", "received_qty": 8}],
                },
                {
                    "grn_number": "WH/IN/00047-ASSIGNED",
                    "state": "ASSIGNED",
                    "received_lines": [{"product_code": "KIT-SPIKE-PRIME", "received_qty": 2}],
                },
            ],
        },
    }


def run_br04_three_way_match(invoice_payload: Dict[str, Any], po_summary: Dict[str, Any]) -> Dict[str, Any]:
    """Faithful Python Decimal port of Java ThreeWayMatchingService.java (BR-04)."""
    discrepancies: List[Dict[str, Any]] = []

    inv_vendor_tax = str((invoice_payload.get("seller") or {}).get("tax_code") or "").strip()
    po_vendor_tax = str(po_summary.get("vendor_tax_code") or "").strip()
    if inv_vendor_tax.lower() != po_vendor_tax.lower():
        discrepancies.append(
            {
                "product_code": "HEADER",
                "reason": "VENDOR_TAX_CODE_MISMATCH",
                "detail": f"Invoice seller tax_code '{inv_vendor_tax}' does not match PO vendor_tax_code '{po_vendor_tax}'",
            }
        )

    po_line_map = {
        str(line["product_code"]).strip(): line
        for line in po_summary.get("po_lines", [])
        if line.get("product_code")
    }

    # Aggregate strictly DONE GRNs (BUG-011: ignore ASSIGNED / DRAFT)
    grn_received: Dict[str, Decimal] = {}
    done_grns: List[str] = []
    for grn in po_summary.get("grn_documents", []):
        if str(grn.get("state") or "").strip().upper() == "DONE":
            grn_no = str(grn.get("grn_number") or "").strip()
            if grn_no and grn_no not in done_grns:
                done_grns.append(grn_no)
            for gline in grn.get("received_lines", []):
                code = str(gline.get("product_code") or "").strip()
                qty = parse_decimal(gline.get("received_qty", 0))
                grn_received[code] = grn_received.get(code, Decimal("0")) + qty

    cumulative_inv_qty: Dict[str, Decimal] = {}
    items = invoice_payload.get("items") or []
    if not items:
        discrepancies.append(
            {
                "product_code": "HEADER",
                "reason": "EMPTY_INVOICE_ITEMS",
                "detail": "Supplier invoice contains zero line items",
            }
        )
    else:
        for item in items:
            code = str(item.get("product_code") or "").strip()
            line_qty = parse_decimal(item.get("quantity", 0))
            inv_price = parse_decimal(item.get("unit_price", 0))
            cumulative_inv_qty[code] = cumulative_inv_qty.get(code, Decimal("0")) + line_qty
            cum_qty = cumulative_inv_qty[code]

            po_line = po_line_map.get(code)
            if po_line is None:
                discrepancies.append(
                    {
                        "product_code": code,
                        "reason": "PRODUCT_NOT_ON_PO",
                        "inv_qty": to_json_number(line_qty),
                        "inv_unit_price": to_json_number(inv_price),
                        "detail": f"Product '{code}' does not exist on PO {po_summary['po_number']}",
                    }
                )
                continue

            po_qty = parse_decimal(po_line.get("ordered_qty", 0))
            po_price = parse_decimal(po_line.get("po_unit_price", 0))
            grn_qty = grn_received.get(code, Decimal("0"))

            if cum_qty > grn_qty:
                discrepancies.append(
                    {
                        "product_code": code,
                        "reason": "QUANTITY_EXCEEDS_GRN",
                        "po_qty": to_json_number(po_qty),
                        "grn_qty": to_json_number(grn_qty),
                        "inv_qty": to_json_number(cum_qty),
                        "po_unit_price": to_json_number(po_price),
                        "inv_unit_price": to_json_number(inv_price),
                        "detail": f"Invoiced quantity ({normalize_decimal(cum_qty)}) exceeds DONE GRN received quantity ({normalize_decimal(grn_qty)})",
                    }
                )

            if po_price <= Decimal("0"):
                price_violation = inv_price != po_price
                variance_ratio = Decimal("0")
            else:
                diff = abs(inv_price - po_price)
                variance_ratio = (diff / po_price).quantize(TEN_DP, rounding=ROUND_HALF_UP)
                price_violation = variance_ratio > PRICE_TOLERANCE_RATIO

            if price_violation:
                variance_pct = (variance_ratio * Decimal("100")).quantize(Decimal("0.01"), rounding=ROUND_HALF_UP)
                discrepancies.append(
                    {
                        "product_code": code,
                        "reason": "PRICE_EXCEEDS_TOLERANCE",
                        "po_qty": to_json_number(po_qty),
                        "grn_qty": to_json_number(grn_qty),
                        "inv_qty": to_json_number(line_qty),
                        "po_unit_price": to_json_number(po_price),
                        "inv_unit_price": to_json_number(inv_price),
                        "variance_percent": float(variance_pct),
                        "detail": (
                            f"Invoice unit price ({normalize_decimal(inv_price)}) differs from PO unit price "
                            f"({normalize_decimal(po_price)}) by {variance_pct}% (> 0.50% tolerance)"
                        ),
                    }
                )

    matched = len(discrepancies) == 0
    return {
        "match_status": "MATCHED" if matched else "DISCREPANCY",
        "payment_authorization": "READY_TO_PAY" if matched else "PAYMENT_LOCKED",
        "grn_number": ",".join(done_grns),
        "discrepancy_details": discrepancies,
    }


def _persist_json_default(obj: Any) -> Any:
    if isinstance(obj, Decimal):
        return {"__decimal__": str(obj)}
    raise TypeError(f"Object of type {type(obj).__name__} is not JSON serializable")


def _persist_json_object_hook(obj: Dict[str, Any]) -> Any:
    if len(obj) == 1 and "__decimal__" in obj and isinstance(obj["__decimal__"], str):
        return Decimal(obj["__decimal__"])
    return obj


def _response_json_default(obj: Any) -> Any:
    if isinstance(obj, Decimal):
        return to_json_number(obj)
    raise TypeError(f"Object of type {type(obj).__name__} is not JSON serializable")


class DemoState:
    def __init__(self, persist: bool = False, data_file: Optional[Path | str] = None) -> None:
        self.lock = threading.Lock()
        self.internal_secret = os.environ.get("INTERNAL_SERVICE_SECRET", DEFAULT_INTERNAL_SECRET)
        self.persist_enabled = bool(persist)
        if data_file is not None:
            self.data_file: Optional[Path] = Path(data_file)
        elif self.persist_enabled:
            self.data_file = DEMO_DIR / "data" / "state.json"
        else:
            self.data_file = None
        self.last_saved_at: Optional[str] = None
        with self.lock:
            self._init_seeded_locked()
            if self.persist_enabled and self.data_file is not None and self.data_file.exists():
                self._load_locked()

    def _init_seeded_locked(self) -> None:
        self.invoice_seq = 127
        self.idempotency_cache: Dict[str, Dict[str, Any]] = {}
        self.tuition_invoices: List[Dict[str, Any]] = []
        self.seeded_pos: Dict[str, Dict[str, Any]] = build_seeded_pos()
        self.processed_invoice_uuids: set[str] = set()
        self.published_events: List[Dict[str, Any]] = []
        self.dlq_messages: List[Dict[str, Any]] = []
        self.reconciliations: List[Dict[str, Any]] = []
        self.audit_logs: List[Dict[str, Any]] = []
        self.audit_seq = 0
        self.last_saved_at = None

    def _persist_locked(self) -> None:
        if not self.persist_enabled or self.data_file is None:
            return
        saved_at = utc_now_iso()
        payload = {
            "schema_version": 1,
            "saved_at": saved_at,
            "invoice_seq": self.invoice_seq,
            "audit_seq": self.audit_seq,
            "idempotency_cache": self.idempotency_cache,
            "tuition_invoices": self.tuition_invoices,
            "seeded_pos": self.seeded_pos,
            "processed_invoice_uuids": sorted(self.processed_invoice_uuids),
            "published_events": self.published_events,
            "dlq_messages": self.dlq_messages,
            "reconciliations": self.reconciliations,
            "audit_logs": self.audit_logs,
        }
        self.data_file.parent.mkdir(parents=True, exist_ok=True)
        tmp_path = self.data_file.with_name(f"{self.data_file.name}.{os.getpid()}.{threading.get_ident()}.tmp")
        try:
            serialized = json.dumps(payload, ensure_ascii=False, indent=2, default=_persist_json_default)
            with open(tmp_path, "w", encoding="utf-8") as fh:
                fh.write(serialized)
                fh.flush()
                os.fsync(fh.fileno())
            os.replace(tmp_path, self.data_file)
            self.last_saved_at = saved_at
        except Exception:
            try:
                if tmp_path.exists():
                    tmp_path.unlink()
            except OSError:
                pass
            raise

    def _load_locked(self) -> None:
        if self.data_file is None:
            return
        required_audit_keys = {
            "id",
            "audit_code",
            "entity_type",
            "reference_number",
            "action",
            "snapshot_before",
            "snapshot_after",
            "previous_hash",
            "current_hash",
            "created_at",
            "_created_at_ms",
        }
        try:
            raw_text = self.data_file.read_text(encoding="utf-8")
            data = json.loads(raw_text, object_hook=_persist_json_object_hook)
            if not isinstance(data, dict):
                raise ValueError("Root JSON must be an object.")

            invoice_seq = int(data["invoice_seq"])
            audit_seq = int(data["audit_seq"])
            idempotency_cache = data["idempotency_cache"]
            tuition_invoices = data["tuition_invoices"]
            seeded_pos = data.get("seeded_pos") or build_seeded_pos()
            processed_uuids = data["processed_invoice_uuids"]
            published_events = data["published_events"]
            dlq_messages = data["dlq_messages"]
            reconciliations = data["reconciliations"]
            audit_logs = data["audit_logs"]
            saved_at = data.get("saved_at")

            if not (
                isinstance(idempotency_cache, dict)
                and isinstance(tuition_invoices, list)
                and isinstance(seeded_pos, dict)
                and isinstance(processed_uuids, list)
                and isinstance(published_events, list)
                and isinstance(dlq_messages, list)
                and isinstance(reconciliations, list)
                and isinstance(audit_logs, list)
            ):
                raise ValueError("Persisted state contains invalid field types.")

            for entry in audit_logs:
                if not isinstance(entry, dict) or not required_audit_keys.issubset(entry.keys()):
                    raise ValueError("Persisted audit log entry is missing required fields.")
                if not isinstance(entry["_created_at_ms"], int):
                    entry["_created_at_ms"] = int(entry["_created_at_ms"])

            self.invoice_seq = invoice_seq
            self.audit_seq = audit_seq
            self.idempotency_cache = idempotency_cache
            self.tuition_invoices = tuition_invoices
            self.seeded_pos = seeded_pos
            self.processed_invoice_uuids = {str(x) for x in processed_uuids}
            self.published_events = published_events
            self.dlq_messages = dlq_messages
            self.reconciliations = reconciliations
            self.audit_logs = audit_logs
            self.last_saved_at = str(saved_at) if saved_at else None
        except (OSError, json.JSONDecodeError, ValueError, TypeError, KeyError) as ex:
            print(f"[Project 3 Demo] Warning: failed to load persisted state ({ex}); starting from clean seeded state.")
            self._init_seeded_locked()

    def persist(self) -> None:
        with self.lock:
            self._persist_locked()

    def persistence_info(self) -> Dict[str, Any]:
        with self.lock:
            return {
                "enabled": self.persist_enabled,
                "file": str(self.data_file) if self.data_file is not None else None,
                "last_saved_at": self.last_saved_at,
            }

    def reset(self) -> None:
        with self.lock:
            self._init_seeded_locked()
            self._persist_locked()

    def next_tuition_seq(self) -> int:
        with self.lock:
            self.invoice_seq += 1
            return self.invoice_seq

    def record_audit(
        self,
        entity_type: str,
        reference_number: str,
        action: str,
        snapshot_before: Dict[str, Any],
        snapshot_after: Dict[str, Any],
    ) -> Dict[str, Any]:
        with self.lock:
            prev_hash = self.audit_logs[-1]["current_hash"] if self.audit_logs else GENESIS_HASH
            self.audit_seq += 1
            audit_id = self.audit_seq
            audit_code = f"AUD-{uuid.uuid4().hex[:12].upper()}"
            created_ms = utc_epoch_ms()
            created_iso = dt.datetime.fromtimestamp(created_ms / 1000.0, tz=dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
            current_hash = compute_chain_hash(
                prev_hash,
                audit_code,
                entity_type,
                reference_number,
                action,
                snapshot_before,
                snapshot_after,
                created_ms,
            )
            entry = {
                "id": audit_id,
                "audit_code": audit_code,
                "entity_type": entity_type,
                "reference_number": reference_number,
                "action": action,
                "snapshot_before": copy.deepcopy(snapshot_before),
                "snapshot_after": copy.deepcopy(snapshot_after),
                "previous_hash": prev_hash,
                "current_hash": current_hash,
                "created_at": created_iso,
                "_created_at_ms": created_ms,
            }
            self.audit_logs.append(entry)
            return entry

    def public_audit_logs(self) -> List[Dict[str, Any]]:
        with self.lock:
            return [{k: v for k, v in row.items() if not k.startswith("_")} for row in self.audit_logs]

    def verify_chain(self) -> Dict[str, Any]:
        with self.lock:
            if not self.audit_logs:
                return {
                    "valid": True,
                    "total_records": 0,
                    "broken_at_id": None,
                    "message": "Audit chain is empty (genesis state valid).",
                    "latest_hash": GENESIS_HASH,
                }

            expected_prev = GENESIS_HASH
            for entry in self.audit_logs:
                if entry["previous_hash"] != expected_prev:
                    return {
                        "valid": False,
                        "total_records": len(self.audit_logs),
                        "broken_at_id": entry["id"],
                        "message": f"Chain link broken at audit id={entry['id']} (previous_hash mismatch).",
                        "latest_hash": entry["current_hash"],
                    }
                recomputed = compute_chain_hash(
                    entry["previous_hash"],
                    entry["audit_code"],
                    entry["entity_type"],
                    entry["reference_number"],
                    entry["action"],
                    entry["snapshot_before"],
                    entry["snapshot_after"],
                    entry["_created_at_ms"],
                )
                if recomputed != entry["current_hash"]:
                    return {
                        "valid": False,
                        "total_records": len(self.audit_logs),
                        "broken_at_id": entry["id"],
                        "message": (
                            f"Hash tampering detected at audit id={entry['id']} "
                            f"(expected={recomputed[:22]}..., stored={entry['current_hash'][:22]}...)."
                        ),
                        "latest_hash": entry["current_hash"],
                    }
                expected_prev = entry["current_hash"]

            return {
                "valid": True,
                "total_records": len(self.audit_logs),
                "broken_at_id": None,
                "message": f"All {len(self.audit_logs)} immutable audit log records verified cleanly.",
                "latest_hash": expected_prev,
            }

    def push_dlq(self, reason: str, raw_preview: str, routing_key: str = "invoice.supplier.failed") -> Dict[str, Any]:
        with self.lock:
            msg = {
                "dlq_id": f"DLQ-{uuid.uuid4().hex[:8].upper()}",
                "exchange": "erp.finance.dlx",
                "queue": "ap.reconciliation.invoice.dlq",
                "routing_key": routing_key,
                "reason": reason,
                "payload_preview": raw_preview[:600],
                "rejected_at": utc_now_iso(),
            }
            self.dlq_messages.insert(0, msg)
            self._persist_locked()
            return msg

    def execute_reconciliation(self, invoice_payload: Dict[str, Any], dedup_uuid: bool = True) -> Dict[str, Any]:
        invoice_uuid = str(invoice_payload.get("invoice_uuid") or f"INV-DEMO-{uuid.uuid4().hex[:8].upper()}")
        po_number = str(invoice_payload.get("po_reference") or "").strip()

        if dedup_uuid:
            with self.lock:
                if invoice_uuid in self.processed_invoice_uuids:
                    return {
                        "deduplicated": True,
                        "invoice_uuid": invoice_uuid,
                        "message": f"Duplicate invoice_uuid '{invoice_uuid}' skipped cleanly (FR-FIN-05).",
                    }

        po_summary = self.seeded_pos.get(po_number)
        if po_summary is None:
            outcome = {
                "match_status": "DISCREPANCY",
                "payment_authorization": "PAYMENT_LOCKED",
                "grn_number": "",
                "discrepancy_details": [
                    {
                        "product_code": "HEADER",
                        "reason": "PO_NOT_FOUND",
                        "detail": f"Purchase Order '{po_number}' not found in Odoo ERP.",
                    }
                ],
            }
        else:
            outcome = run_br04_three_way_match(invoice_payload, po_summary)

        rec_code = f"REC-{dt.datetime.now(dt.timezone.utc):%Y%m%d}-{uuid.uuid4().hex[:6].upper()}"
        reconciled_at = utc_now_iso()
        rec_record = {
            "reconciliation_code": rec_code,
            "invoice_uuid": invoice_uuid,
            "invoice_number": str(invoice_payload.get("invoice_number") or "0000842"),
            "po_number": po_number,
            "grn_number": outcome["grn_number"],
            "match_status": outcome["match_status"],
            "payment_authorization": outcome["payment_authorization"],
            "discrepancy_details": outcome["discrepancy_details"],
            "reconciled_at": reconciled_at,
        }

        audit_entry = self.record_audit(
            entity_type="THREE_WAY_MATCHING",
            reference_number=po_number or invoice_uuid,
            action=outcome["match_status"],
            snapshot_before={
                "invoice_uuid": invoice_uuid,
                "po_number": po_number,
                "seller_tax_code": (invoice_payload.get("seller") or {}).get("tax_code", ""),
                "items": [
                    {
                        "product_code": it.get("product_code"),
                        "quantity": to_json_number(parse_decimal(it.get("quantity", 0))),
                        "unit_price": to_json_number(parse_decimal(it.get("unit_price", 0))),
                    }
                    for it in invoice_payload.get("items", [])
                ],
            },
            snapshot_after={
                "reconciliation_code": rec_code,
                "match_status": outcome["match_status"],
                "payment_authorization": outcome["payment_authorization"],
                "grn_number": outcome["grn_number"],
                "discrepancy_count": len(outcome["discrepancy_details"]),
            },
        )
        rec_record["audit_hash"] = audit_entry["current_hash"]

        with self.lock:
            self.processed_invoice_uuids.add(invoice_uuid)
            self.reconciliations.insert(0, rec_record)
            self._persist_locked()
        return rec_record

    def snapshot(self) -> Dict[str, Any]:
        chain = self.verify_chain()
        with self.lock:
            return {
                "seeded_pos": copy.deepcopy(list(self.seeded_pos.values())),
                "idempotency_keys": list(self.idempotency_cache.keys()),
                "tuition_invoices": copy.deepcopy(self.tuition_invoices),
                "published_events": copy.deepcopy(self.published_events),
                "dlq_messages": copy.deepcopy(self.dlq_messages),
                "reconciliations": copy.deepcopy(self.reconciliations),
                "audit_logs": [{k: v for k, v in row.items() if not k.startswith("_")} for row in self.audit_logs],
                "chain_verification": chain,
                "persistence": {
                    "enabled": self.persist_enabled,
                    "file": str(self.data_file) if self.data_file is not None else None,
                    "last_saved_at": self.last_saved_at,
                },
                "sample_unsigned_xml": DEFAULT_SAMPLE_UNSIGNED_XML,
            }


def _extract_xml_bytes(content_type: str, raw_body: bytes) -> bytes:
    """Handle raw application/xml, text/xml, or multipart/form-data file upload."""
    if "multipart/form-data" in content_type.lower():
        m = re.search(r'boundary=(?:"([^"]+)"|([^;\s]+))', content_type, re.IGNORECASE)
        if m:
            boundary = (m.group(1) or m.group(2)).encode("utf-8")
            for part in raw_body.split(b"--" + boundary):
                if b"Content-Disposition" in part and (b'name="file"' in part or b"filename=" in part):
                    sep = b"\r\n\r\n" if b"\r\n\r\n" in part else b"\n\n"
                    if sep in part:
                        content = part.split(sep, 1)[1]
                        if content.endswith(b"\r\n"):
                            content = content[:-2]
                        elif content.endswith(b"\n"):
                            content = content[:-1]
                        return content
    return raw_body


def make_handler(state: DemoState):
    class DemoRequestHandler(BaseHTTPRequestHandler):
        def log_message(self, format: str, *args: Any) -> None:  # noqa: A002
            return  # keep test output clean

        def _send_json(self, status: int, payload: Dict[str, Any]) -> None:
            raw = json.dumps(payload, ensure_ascii=False, default=_response_json_default).encode("utf-8")
            self.send_response(status)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(raw)))
            self.send_header("Access-Control-Allow-Origin", "*")
            self.end_headers()
            self.wfile.write(raw)

        def _send_bytes(self, status: int, content_type: str, body: bytes) -> None:
            self.send_response(status)
            self.send_header("Content-Type", content_type)
            self.send_header("Content-Length", str(len(body)))
            self.send_header("Access-Control-Allow-Origin", "*")
            self.end_headers()
            self.wfile.write(body)

        def _read_body(self) -> bytes:
            length = int(self.headers.get("Content-Length") or "0")
            return self.rfile.read(length) if length > 0 else b""

        def _require_api_key(self) -> bool:
            provided = self.headers.get("X-Internal-Api-Key", "")
            expected = state.internal_secret
            if not provided or not hmac.compare_digest(provided.encode("utf-8"), expected.encode("utf-8")):
                self._send_json(
                    401,
                    api_fail(
                        "ERR_UNAUTHORIZED",
                        "Xác thực dịch vụ nội bộ thất bại.",
                        [{"field": "X-Internal-Api-Key", "detail": "Missing or invalid X-Internal-Api-Key."}],
                    ),
                )
                return False
            return True

        def do_OPTIONS(self) -> None:  # noqa: N802
            self.send_response(204)
            self.send_header("Access-Control-Allow-Origin", "*")
            self.send_header("Access-Control-Allow-Headers", "Content-Type, X-Internal-Api-Key, X-Idempotency-Key")
            self.send_header("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
            self.end_headers()

        def do_GET(self) -> None:  # noqa: N802
            path = unquote(urlparse(self.path).path)

            if path in ("/", "/index.html"):
                if INDEX_HTML_PATH.exists():
                    self._send_bytes(200, "text/html; charset=utf-8", INDEX_HTML_PATH.read_bytes())
                else:
                    self._send_bytes(200, "text/plain; charset=utf-8", b"Demo UI missing demo/index.html")
                return

            if path == "/health":
                self._send_json(
                    200,
                    api_ok(
                        "HEALTH_OK",
                        "Project 3 standalone demo (Service 3A + 3B) is healthy.",
                        {
                            "service": "project-3-standalone-demo",
                            "status": "UP",
                            "mode": "in-memory-stdlib",
                            "persistence": state.persistence_info(),
                        },
                    ),
                )
                return

            if path == "/api/demo/state":
                self._send_json(200, api_ok("DEMO_STATE", "Loaded standalone demo state.", state.snapshot()))
                return

            if path == "/api/v1/ap/reconciliations":
                with state.lock:
                    data = copy.deepcopy(state.reconciliations)
                self._send_json(200, api_ok("RECONCILIATIONS_LISTED", "Lấy danh sách kết quả đối soát 3 chiều thành công.", data))
                return

            if path.startswith("/api/v1/ap/reconciliations/"):
                po_num = path.split("/api/v1/ap/reconciliations/", 1)[1].strip()
                with state.lock:
                    data = [copy.deepcopy(r) for r in state.reconciliations if r["po_number"].lower() == po_num.lower()]
                self._send_json(200, api_ok("RECONCILIATIONS_BY_PO", f"Lấy kết quả đối soát cho PO {po_num} thành công.", data))
                return

            if path == "/api/v1/ap/audit-logs":
                self._send_json(200, api_ok("AUDIT_LOGS_LISTED", "Lấy lịch sử kiểm toán bất biến thành công.", state.public_audit_logs()))
                return

            if path == "/api/v1/ap/audit-logs/verify-chain":
                result = state.verify_chain()
                code = "AUDIT_CHAIN_VALID" if result["valid"] else "ERR_AUDIT_CHAIN_BROKEN"
                self._send_json(200, api_ok(code, result["message"], result))
                return

            self._send_json(404, api_fail("ERR_NOT_FOUND", f"Endpoint not found: {path}"))

        def do_POST(self) -> None:  # noqa: N802
            path = unquote(urlparse(self.path).path)
            raw_body = self._read_body()
            content_type = self.headers.get("Content-Type", "")

            if path == "/api/v1/einvoice/tuition/issue":
                if not self._require_api_key():
                    return
                try:
                    req = json.loads(raw_body.decode("utf-8") or "{}")
                except (UnicodeDecodeError, json.JSONDecodeError) as ex:
                    self._send_json(400, api_fail("ERR_INVALID_INVOICE_PAYLOAD", "Invalid JSON body.", [{"field": "body", "detail": str(ex)}]))
                    return

                idem_key = (self.headers.get("X-Idempotency-Key") or str(req.get("idempotency_key") or "")).strip()
                if not idem_key:
                    self._send_json(
                        400,
                        api_fail(
                            "ERR_MISSING_IDEMPOTENCY_KEY",
                            "Thiếu khóa idempotency_key.",
                            [{"field": "idempotency_key", "detail": "Provide X-Idempotency-Key header or idempotency_key body field."}],
                        ),
                    )
                    return

                order_name = str(req.get("order_name") or "").strip()
                items = req.get("items") or []
                if not order_name or not isinstance(items, list) or len(items) == 0:
                    self._send_json(
                        400,
                        api_fail(
                            "ERR_INVALID_INVOICE_PAYLOAD",
                            "Dữ liệu phát hành hóa đơn không hợp lệ.",
                            [{"field": "order_name/items", "detail": "order_name and at least one item are required."}],
                        ),
                    )
                    return

                numeric_errors: List[Dict[str, str]] = []
                try:
                    total_amount = parse_decimal(req.get("total_amount", 0))
                    if total_amount < Decimal("0"):
                        numeric_errors.append({"field": "total_amount", "detail": "total_amount must be >= 0."})
                except InvalidOperation:
                    numeric_errors.append({"field": "total_amount", "detail": "total_amount must be a valid decimal."})

                for i, item in enumerate(items):
                    try:
                        if parse_decimal(item.get("quantity", 0)) <= Decimal("0"):
                            numeric_errors.append({"field": f"items[{i}].quantity", "detail": "quantity must be > 0."})
                    except InvalidOperation:
                        numeric_errors.append({"field": f"items[{i}].quantity", "detail": "quantity must be a valid decimal."})
                    try:
                        if parse_decimal(item.get("unit_price", 0)) < Decimal("0"):
                            numeric_errors.append({"field": f"items[{i}].unit_price", "detail": "unit_price must be >= 0."})
                    except InvalidOperation:
                        numeric_errors.append({"field": f"items[{i}].unit_price", "detail": "unit_price must be a valid decimal."})
                    try:
                        if parse_decimal(item.get("vat_rate", 0)) < Decimal("0"):
                            numeric_errors.append({"field": f"items[{i}].vat_rate", "detail": "vat_rate must be >= 0."})
                    except InvalidOperation:
                        numeric_errors.append({"field": f"items[{i}].vat_rate", "detail": "vat_rate must be a valid decimal."})

                if numeric_errors:
                    self._send_json(
                        400,
                        api_fail("ERR_INVALID_INVOICE_PAYLOAD", "Giá trị số lượng, đơn giá hoặc tổng tiền hóa đơn không hợp lệ.", numeric_errors),
                    )
                    return

                with state.lock:
                    cached = state.idempotency_cache.get(idem_key)
                if cached is not None:
                    self._send_json(
                        200,
                        api_ok("EINVOICE_ISSUED", "Hóa đơn điện tử đã được phát hành trước đó (Idempotent replay).", cached),
                    )
                    return

                seq = state.next_tuition_seq()
                invoice_number = f"{seq:07d}"
                lookup_code = f"TRACUU-{uuid.uuid4().hex[:8].upper()}"
                signed_at = utc_now_iso()
                ym = dt.datetime.now(dt.timezone.utc).strftime("%Y/%m")
                xml_preview = build_tuition_xml(req, invoice_number, lookup_code, signed_at)
                issued = {
                    "invoice_template": "1C26TAA",
                    "invoice_number": invoice_number,
                    "lookup_code": lookup_code,
                    "order_name": order_name,
                    "idempotency_key": idem_key,
                    "signed_at": signed_at,
                    "signature_serial": DEMO_CERT_SERIAL,
                    "xml_storage_path": f"/invoices/out/{ym}/{invoice_number}_signed.xml",
                    "xml_preview": xml_preview,
                }
                with state.lock:
                    state.idempotency_cache[idem_key] = issued
                    state.tuition_invoices.insert(0, issued)
                    state._persist_locked()
                self._send_json(201, api_ok("EINVOICE_ISSUED", "Phát hành và ký số hóa đơn điện tử thành công.", issued))
                return

            if path == "/api/v1/einvoice/supplier/sign-sample":
                if not self._require_api_key():
                    return
                xml_bytes = _extract_xml_bytes(content_type, raw_body)
                if not xml_bytes.strip():
                    self._send_json(
                        400,
                        api_fail("ERR_EMPTY_XML_PAYLOAD", "Không tìm thấy dữ liệu XML để ký mẫu.", [{"field": "xml", "detail": "Provide raw application/xml body or multipart 'file'."}]),
                    )
                    return
                try:
                    signed_xml = sign_xml_envelope(xml_bytes.decode("utf-8-sig"), reference_uri="#DLHDon")
                    self._send_bytes(200, "application/xml; charset=utf-8", signed_xml.encode("utf-8"))
                except Exception as ex:
                    self._send_json(400, api_fail("ERR_MALFORMED_XML", "Không thể đọc hoặc ký tài liệu XML.", [{"field": "xml", "detail": str(ex)}]))
                return

            if path == "/api/v1/einvoice/supplier/upload-xml":
                if not self._require_api_key():
                    return
                xml_bytes = _extract_xml_bytes(content_type, raw_body)
                if not xml_bytes.strip():
                    self._send_json(
                        400,
                        api_fail("ERR_EMPTY_XML_PAYLOAD", "Không tìm thấy dữ liệu XML hóa đơn nhà cung cấp.", [{"field": "file", "detail": "Upload multipart 'file' or raw application/xml body."}]),
                    )
                    return

                is_valid, err_detail, payload = verify_and_parse_supplier_xml(xml_bytes)
                if not is_valid or payload is None:
                    dlq_msg = state.push_dlq(
                        err_detail or "Signature verification failed.",
                        xml_bytes.decode("utf-8", errors="replace"),
                    )
                    self._send_json(
                        422,
                        api_fail(
                            "ERR_INVALID_XML_SIGNATURE",
                            "Chữ ký số XML không hợp lệ hoặc nội dung hóa đơn đã bị chỉnh sửa.",
                            [
                                {"field": "xml_signature", "detail": err_detail or "Signature verification failed."},
                                {"field": "dlq_id", "detail": f"Logged rejected message to {dlq_msg['queue']} ({dlq_msg['dlq_id']})."},
                            ],
                        ),
                    )
                    return

                event = {
                    "event_id": f"EVT-{uuid.uuid4()}",
                    "event_type": "invoice.supplier.verified",
                    "exchange": "erp.finance.exchange",
                    "queue": "ap.reconciliation.invoice.queue",
                    "occurred_at": utc_now_iso(),
                    "payload": payload,
                }
                with state.lock:
                    state.published_events.insert(0, event)

                reconciliation = state.execute_reconciliation(payload, dedup_uuid=True)
                if reconciliation.get("deduplicated"):
                    state.persist()
                response_data = copy.deepcopy(event)
                response_data["reconciliation"] = reconciliation
                self._send_json(
                    202,
                    api_ok("SUPPLIER_INVOICE_VERIFIED", "Xác thực chữ ký số XML thành công, đã phát hành sự kiện và chạy đối soát BR-04.", response_data),
                )
                return

            if path == "/api/demo/ap/reconcile":
                try:
                    req = json.loads(raw_body.decode("utf-8") or "{}")
                except json.JSONDecodeError as ex:
                    self._send_json(400, api_fail("ERR_INVALID_JSON", str(ex)))
                    return

                po_number = str(req.get("po_number") or "PO-2026-0031").strip()
                tax_code = str(req.get("vendor_tax_code") or "0108889999").strip()
                product_code = str(req.get("product_code") or "KIT-SPIKE-PRIME").strip()
                qty = parse_decimal(req.get("quantity", 10))
                unit_price = parse_decimal(req.get("unit_price", 11500000))
                inv_uuid = str(req.get("invoice_uuid") or f"INV-BVA-{uuid.uuid4().hex[:8].upper()}")

                sim_payload = {
                    "invoice_uuid": inv_uuid,
                    "invoice_number": str(req.get("invoice_number") or f"{uuid.uuid4().int % 9000000 + 1000000:07d}"),
                    "po_reference": po_number,
                    "seller": {"tax_code": tax_code, "company_name": "Demo Supplier"},
                    "items": [{"line_no": 1, "product_code": product_code, "quantity": to_json_number(qty), "unit_price": to_json_number(unit_price)}],
                }
                rec = state.execute_reconciliation(sim_payload, dedup_uuid=False)
                self._send_json(200, api_ok("RECONCILIATION_COMPLETED", f"BR-04 3-Way Match completed: {rec['match_status']}.", rec))
                return

            if path == "/api/demo/simulate-tamper":
                try:
                    req = json.loads(raw_body.decode("utf-8") or "{}") if raw_body else {}
                except json.JSONDecodeError:
                    req = {}
                target_id = req.get("id")
                with state.lock:
                    if not state.audit_logs:
                        self._send_json(400, api_fail("ERR_NO_AUDIT_RECORDS", "No audit records exist yet. Run a reconciliation first."))
                        return
                    target = None
                    if target_id is not None:
                        target = next((r for r in state.audit_logs if r["id"] == int(target_id)), None)
                    if target is None:
                        target = state.audit_logs[0]
                    # Simulate illegal SQL UPDATE bypassing DB trigger
                    target["snapshot_after"]["payment_authorization"] = "READY_TO_PAY_TAMPERED"
                    target["snapshot_after"]["tampered_note"] = "Simulated unauthorized SQL UPDATE"
                    tampered_id = target["id"]
                    state._persist_locked()
                verification = state.verify_chain()
                self._send_json(
                    200,
                    api_ok(
                        "TAMPER_SIMULATED",
                        f"Simulated unauthorized SQL UPDATE on immutable_audit_logs id={tampered_id}.",
                        {"tampered_id": tampered_id, "verification": verification},
                    ),
                )
                return

            if path == "/api/demo/reset":
                state.reset()
                self._send_json(200, api_ok("DEMO_RESET", "Standalone demo state reset cleanly.", state.snapshot()))
                return

            self._send_json(404, api_fail("ERR_NOT_FOUND", f"Endpoint not found: {path}"))

    return DemoRequestHandler


def create_server(
    host: str = "127.0.0.1",
    port: int = 0,
    persist: bool = False,
    data_file: Optional[Path | str] = None,
) -> Tuple[ThreadingHTTPServer, DemoState]:
    """Create a configured HTTP server and isolated DemoState (ideal for unittest)."""
    state = DemoState(persist=persist, data_file=data_file)
    server = ThreadingHTTPServer((host, port), make_handler(state))
    return server, state


def main() -> None:
    data_file = Path(
        os.environ.get(
            "FINANCE_DEMO_DATA_FILE",
            str(Path(__file__).resolve().parent / "data" / "state.json"),
        )
    )
    server, state = create_server(host="0.0.0.0", port=PORT, persist=True, data_file=data_file)
    print(f"[Project 3 Demo] Running at http://localhost:{PORT}")
    print(f"[Project 3 Demo] X-Internal-Api-Key: {state.internal_secret}")
    print(f"[Project 3 Demo] Persistence: enabled ({data_file})")
    print("[Project 3 Demo] Press Ctrl+C to stop.")
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("\n[Project 3 Demo] Stopping server...")
    finally:
        server.server_close()


if __name__ == "__main__":
    main()
