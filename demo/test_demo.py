#!/usr/bin/env python3
"""Automated unit & integration tests for Project 3 Zero-Dependency Standalone Demo."""

from __future__ import annotations

import json
import sys
import tempfile
import threading
import unittest
import urllib.error
import urllib.request
from pathlib import Path

DEMO_DIR = Path(__file__).resolve().parent
if str(DEMO_DIR) not in sys.path:
    sys.path.insert(0, str(DEMO_DIR))

from run_demo import DEFAULT_INTERNAL_SECRET, DEFAULT_SAMPLE_UNSIGNED_XML, create_server  # noqa: E402


class StandaloneDemoTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        cls.server, cls.state = create_server(host="127.0.0.1", port=0)
        cls.port = cls.server.server_address[1]
        cls.base_url = f"http://127.0.0.1:{cls.port}"
        cls.thread = threading.Thread(target=cls.server.serve_forever, daemon=True)
        cls.thread.start()

    @classmethod
    def tearDownClass(cls) -> None:
        cls.server.shutdown()
        cls.server.server_close()

    def setUp(self) -> None:
        self.state.reset()

    def _request(
        self,
        method: str,
        path: str,
        body: bytes | None = None,
        headers: dict[str, str] | None = None,
    ) -> tuple[int, str, dict | None]:
        req = urllib.request.Request(
            url=f"{self.base_url}{path}",
            data=body,
            headers=headers or {},
            method=method,
        )
        try:
            with urllib.request.urlopen(req, timeout=5) as resp:
                raw = resp.read().decode("utf-8")
                ctype = resp.headers.get("Content-Type", "")
                parsed = json.loads(raw) if "application/json" in ctype else None
                return resp.status, raw, parsed
        except urllib.error.HTTPError as err:
            try:
                raw = err.read().decode("utf-8")
                ctype = err.headers.get("Content-Type", "")
                parsed = json.loads(raw) if "application/json" in ctype else None
                return err.code, raw, parsed
            finally:
                err.close()

    def test_health_and_ui_index(self) -> None:
        status, _, data = self._request("GET", "/health")
        self.assertEqual(status, 200)
        self.assertTrue(data["success"])
        self.assertEqual(data["code"], "HEALTH_OK")

        ui_status, html, _ = self._request("GET", "/")
        self.assertEqual(ui_status, 200)
        self.assertIn("Circular 78", html)

    def test_internal_api_key_enforcement_401(self) -> None:
        payload = json.dumps(
            {
                "order_name": "SO-2026-01042",
                "total_amount": 4500000,
                "items": [{"line_no": 1, "item_code": "C1", "quantity": 1, "unit_price": 4500000, "vat_rate": 0}],
            }
        ).encode("utf-8")
        # Missing header
        status, _, data = self._request(
            "POST",
            "/api/v1/einvoice/tuition/issue",
            body=payload,
            headers={"Content-Type": "application/json", "X-Idempotency-Key": "KEY-1"},
        )
        self.assertEqual(status, 401)
        self.assertEqual(data["code"], "ERR_UNAUTHORIZED")

        # Wrong header
        status, _, data = self._request(
            "POST",
            "/api/v1/einvoice/tuition/issue",
            body=payload,
            headers={
                "Content-Type": "application/json",
                "X-Internal-Api-Key": "wrong_secret",
                "X-Idempotency-Key": "KEY-1",
            },
        )
        self.assertEqual(status, 401)
        self.assertEqual(data["code"], "ERR_UNAUTHORIZED")

    def test_tuition_issue_201_replay_200_and_negative_bound_400(self) -> None:
        headers = {
            "Content-Type": "application/json",
            "X-Internal-Api-Key": DEFAULT_INTERNAL_SECRET,
            "X-Idempotency-Key": "INV-SO-2026-01042",
        }
        payload = json.dumps(
            {
                "order_name": "SO-2026-01042",
                "currency": "VND",
                "buyer": {"buyer_name": "Nguyen Van A", "student_name": "Nguyen Minh An"},
                "items": [
                    {
                        "line_no": 1,
                        "item_code": "COURSE-ROBOTICS-L1",
                        "item_name": "Robotics L1",
                        "unit": "Khoa",
                        "quantity": 1,
                        "unit_price": 4500000,
                        "vat_rate": 0,
                        "line_total": 4500000,
                    }
                ],
                "total_amount": 4500000,
            }
        ).encode("utf-8")

        s1, _, d1 = self._request("POST", "/api/v1/einvoice/tuition/issue", body=payload, headers=headers)
        self.assertEqual(s1, 201)
        self.assertEqual(d1["code"], "EINVOICE_ISSUED")
        self.assertTrue(d1["data"]["lookup_code"].startswith("TRACUU-"))
        self.assertIn("<HDon>", d1["data"]["xml_preview"])
        self.assertIn("<Signature", d1["data"]["xml_preview"])

        # Replay same key -> 200 OK with identical invoice_number and lookup_code
        s2, _, d2 = self._request("POST", "/api/v1/einvoice/tuition/issue", body=payload, headers=headers)
        self.assertEqual(s2, 200)
        self.assertEqual(d2["data"]["invoice_number"], d1["data"]["invoice_number"])
        self.assertEqual(d2["data"]["lookup_code"], d1["data"]["lookup_code"])

        # BUG-007 negative total_amount & zero quantity -> 400
        bad_headers = {**headers, "X-Idempotency-Key": "INV-BAD-001"}
        bad_payload = json.dumps(
            {
                "order_name": "SO-BAD",
                "total_amount": -100,
                "items": [{"line_no": 1, "item_code": "C1", "quantity": 0, "unit_price": 1000, "vat_rate": 0}],
            }
        ).encode("utf-8")
        s3, _, d3 = self._request("POST", "/api/v1/einvoice/tuition/issue", body=bad_payload, headers=bad_headers)
        self.assertEqual(s3, 400)
        self.assertEqual(d3["code"], "ERR_INVALID_INVOICE_PAYLOAD")
        self.assertGreaterEqual(len(d3["errors"]), 2)

    def test_signed_supplier_xml_roundtrip_and_auto_reconcile(self) -> None:
        hdr = {"Content-Type": "application/xml", "X-Internal-Api-Key": DEFAULT_INTERNAL_SECRET}
        s_sign, signed_xml, _ = self._request(
            "POST",
            "/api/v1/einvoice/supplier/sign-sample",
            body=DEFAULT_SAMPLE_UNSIGNED_XML.encode("utf-8"),
            headers=hdr,
        )
        self.assertEqual(s_sign, 200)
        self.assertIn("<Signature", signed_xml)
        self.assertIn('URI="#DLHDon"', signed_xml)

        s_up, _, up_data = self._request(
            "POST",
            "/api/v1/einvoice/supplier/upload-xml",
            body=signed_xml.encode("utf-8"),
            headers=hdr,
        )
        self.assertEqual(s_up, 202)
        self.assertEqual(up_data["code"], "SUPPLIER_INVOICE_VERIFIED")
        self.assertTrue(up_data["data"]["payload"]["raw_xml_hash"].startswith("sha256:"))
        self.assertEqual(up_data["data"]["reconciliation"]["match_status"], "MATCHED")
        self.assertEqual(up_data["data"]["reconciliation"]["payment_authorization"], "READY_TO_PAY")

        # Verify query endpoint
        s_rec, _, rec_data = self._request("GET", "/api/v1/ap/reconciliations/PO-2026-0031")
        self.assertEqual(s_rec, 200)
        self.assertEqual(len(rec_data["data"]), 1)

    def test_tampered_price_xsw_and_unsigned_xml_422_and_dlq(self) -> None:
        hdr = {"Content-Type": "application/xml", "X-Internal-Api-Key": DEFAULT_INTERNAL_SECRET}
        _, signed_xml, _ = self._request(
            "POST",
            "/api/v1/einvoice/supplier/sign-sample",
            body=DEFAULT_SAMPLE_UNSIGNED_XML.encode("utf-8"),
            headers=hdr,
        )

        # 1. Tampered <DGia>
        tampered = signed_xml.replace("<DGia>11500000</DGia>", "<DGia>12500000</DGia>")
        s1, _, d1 = self._request("POST", "/api/v1/einvoice/supplier/upload-xml", body=tampered.encode("utf-8"), headers=hdr)
        self.assertEqual(s1, 422)
        self.assertEqual(d1["code"], "ERR_INVALID_XML_SIGNATURE")

        # 2. XSW non-root Reference URI
        xsw = signed_xml.replace('URI="#DLHDon"', 'URI="#WrappedFakeNode"')
        s2, _, d2 = self._request("POST", "/api/v1/einvoice/supplier/upload-xml", body=xsw.encode("utf-8"), headers=hdr)
        self.assertEqual(s2, 422)
        self.assertEqual(d2["code"], "ERR_INVALID_XML_SIGNATURE")

        # 3. Unsigned XML
        s3, _, d3 = self._request(
            "POST",
            "/api/v1/einvoice/supplier/upload-xml",
            body=DEFAULT_SAMPLE_UNSIGNED_XML.encode("utf-8"),
            headers=hdr,
        )
        self.assertEqual(s3, 422)
        self.assertEqual(d3["code"], "ERR_INVALID_XML_SIGNATURE")

        # All 3 rejected messages recorded in DLQ
        _, _, st = self._request("GET", "/api/demo/state")
        self.assertEqual(len(st["data"]["dlq_messages"]), 3)
        self.assertEqual(len(st["data"]["published_events"]), 0)

    def test_br04_bva_tolerance_partial_grn_and_wrong_mst(self) -> None:
        def reconcile(body: dict) -> dict:
            status, _, data = self._request(
                "POST",
                "/api/demo/ap/reconcile",
                body=json.dumps(body).encode("utf-8"),
                headers={"Content-Type": "application/json"},
            )
            self.assertEqual(status, 200)
            return data["data"]

        # +0.50% boundary (11,500,000 * 1.005 = 11,557,500) -> MATCHED
        r_ok = reconcile({"po_number": "PO-2026-0031", "quantity": 10, "unit_price": 11557500})
        self.assertEqual(r_ok["match_status"], "MATCHED")
        self.assertEqual(r_ok["payment_authorization"], "READY_TO_PAY")

        # +0.51% (11,500,000 * 1.0051 = 11,558,650) -> DISCREPANCY
        r_over = reconcile({"po_number": "PO-2026-0031", "quantity": 10, "unit_price": 11558650})
        self.assertEqual(r_over["match_status"], "DISCREPANCY")
        self.assertEqual(r_over["payment_authorization"], "PAYMENT_LOCKED")
        self.assertTrue(any(d["reason"] == "PRICE_EXCEEDS_TOLERANCE" for d in r_over["discrepancy_details"]))

        # PO-2026-0032: DONE=8, ASSIGNED=2 -> qty=9 fails (BUG-011)
        r_grn = reconcile({"po_number": "PO-2026-0032", "quantity": 9, "unit_price": 11500000})
        self.assertEqual(r_grn["match_status"], "DISCREPANCY")
        self.assertEqual(r_grn["grn_number"], "WH/IN/00046")
        self.assertTrue(
            any(d["reason"] == "QUANTITY_EXCEEDS_GRN" and d["grn_qty"] == 8 for d in r_grn["discrepancy_details"])
        )

        # Wrong MST -> VENDOR_TAX_CODE_MISMATCH
        r_mst = reconcile({"po_number": "PO-2026-0031", "vendor_tax_code": "0109999999", "quantity": 10, "unit_price": 11500000})
        self.assertEqual(r_mst["match_status"], "DISCREPANCY")
        self.assertTrue(any(d["reason"] == "VENDOR_TAX_CODE_MISMATCH" for d in r_mst["discrepancy_details"]))

    def test_audit_hash_chain_tamper_detection_and_reset(self) -> None:
        hdr = {"Content-Type": "application/json"}
        self._request("POST", "/api/demo/ap/reconcile", body=json.dumps({"po_number": "PO-2026-0031", "quantity": 10, "unit_price": 11500000}).encode("utf-8"), headers=hdr)
        self._request("POST", "/api/demo/ap/reconcile", body=json.dumps({"po_number": "PO-2026-0032", "quantity": 10, "unit_price": 11500000}).encode("utf-8"), headers=hdr)

        s_v1, _, v1 = self._request("GET", "/api/v1/ap/audit-logs/verify-chain")
        self.assertEqual(s_v1, 200)
        self.assertEqual(v1["code"], "AUDIT_CHAIN_VALID")
        self.assertTrue(v1["data"]["valid"])
        self.assertEqual(v1["data"]["total_records"], 2)

        # Tamper record #2
        s_t, _, t_data = self._request("POST", "/api/demo/simulate-tamper", body=json.dumps({"id": 2}).encode("utf-8"), headers=hdr)
        self.assertEqual(s_t, 200)
        self.assertFalse(t_data["data"]["verification"]["valid"])
        self.assertEqual(t_data["data"]["verification"]["broken_at_id"], 2)

        s_v2, _, v2 = self._request("GET", "/api/v1/ap/audit-logs/verify-chain")
        self.assertEqual(s_v2, 200)
        self.assertEqual(v2["code"], "ERR_AUDIT_CHAIN_BROKEN")
        self.assertFalse(v2["data"]["valid"])
        self.assertEqual(v2["data"]["broken_at_id"], 2)

        # Reset restores valid empty genesis chain
        s_r, _, _ = self._request("POST", "/api/demo/reset")
        self.assertEqual(s_r, 200)
        _, _, v3 = self._request("GET", "/api/v1/ap/audit-logs/verify-chain")
        self.assertTrue(v3["data"]["valid"])
        self.assertEqual(v3["data"]["total_records"], 0)

    def test_atomic_json_persistence_across_restart(self) -> None:
        with tempfile.TemporaryDirectory() as tmpdir:
            state_file = Path(tmpdir) / "nested" / "state.json"

            # Helper for issuing requests to an arbitrary base_url
            def call(base_url: str, method: str, path: str, body: bytes | None = None, headers: dict[str, str] | None = None):
                req = urllib.request.Request(
                    url=f"{base_url}{path}",
                    data=body,
                    headers=headers or {},
                    method=method,
                )
                try:
                    with urllib.request.urlopen(req, timeout=5) as resp:
                        raw = resp.read().decode("utf-8")
                        return resp.status, json.loads(raw)
                except urllib.error.HTTPError as err:
                    try:
                        raw = err.read().decode("utf-8")
                        return err.code, json.loads(raw)
                    finally:
                        err.close()

            # Server #1: issue tuition invoice + run BR-04 reconciliation
            srv1, _ = create_server(host="127.0.0.1", port=0, persist=True, data_file=state_file)
            base1 = f"http://127.0.0.1:{srv1.server_address[1]}"
            t1 = threading.Thread(target=srv1.serve_forever, daemon=True)
            t1.start()
            try:
                s_h1, h1 = call(base1, "GET", "/health")
                self.assertEqual(s_h1, 200)
                self.assertTrue(h1["data"]["persistence"]["enabled"])
                self.assertEqual(Path(h1["data"]["persistence"]["file"]), state_file)

                issue_body = json.dumps(
                    {
                        "order_name": "SO-PERSIST-001",
                        "currency": "VND",
                        "buyer": {"buyer_name": "Phụ huynh A", "student_name": "Học viên B"},
                        "items": [
                            {
                                "line_no": 1,
                                "item_code": "COURSE-ROBOTICS-L1",
                                "item_name": "Robotics L1",
                                "unit": "Khóa",
                                "quantity": 1,
                                "unit_price": 4500000,
                                "vat_rate": 0,
                                "line_total": 4500000,
                            }
                        ],
                        "total_amount": 4500000,
                    }
                ).encode("utf-8")
                issue_hdr = {
                    "Content-Type": "application/json",
                    "X-Internal-Api-Key": DEFAULT_INTERNAL_SECRET,
                    "X-Idempotency-Key": "INV-PERSIST-001",
                }
                s_inv, inv1 = call(base1, "POST", "/api/v1/einvoice/tuition/issue", body=issue_body, headers=issue_hdr)
                self.assertEqual(s_inv, 201)
                inv_num = inv1["data"]["invoice_number"]
                lookup_code = inv1["data"]["lookup_code"]

                rec_body = json.dumps({"po_number": "PO-2026-0031", "quantity": 10, "unit_price": 11557500}).encode("utf-8")
                s_rec, rec1 = call(base1, "POST", "/api/demo/ap/reconcile", body=rec_body, headers={"Content-Type": "application/json"})
                self.assertEqual(s_rec, 200)
                self.assertEqual(rec1["data"]["match_status"], "MATCHED")
                rec_code = rec1["data"]["reconciliation_code"]
                self.assertTrue(state_file.exists())
            finally:
                srv1.shutdown()
                srv1.server_close()

            # Server #2: load from the same state.json and verify state + SHA-256 chain
            srv2, _ = create_server(host="127.0.0.1", port=0, persist=True, data_file=state_file)
            base2 = f"http://127.0.0.1:{srv2.server_address[1]}"
            t2 = threading.Thread(target=srv2.serve_forever, daemon=True)
            t2.start()
            try:
                s_st, st = call(base2, "GET", "/api/demo/state")
                self.assertEqual(s_st, 200)
                self.assertTrue(st["data"]["persistence"]["enabled"])
                self.assertIsNotNone(st["data"]["persistence"]["last_saved_at"])
                self.assertEqual(len(st["data"]["tuition_invoices"]), 1)
                self.assertEqual(st["data"]["tuition_invoices"][0]["invoice_number"], inv_num)
                self.assertEqual(st["data"]["tuition_invoices"][0]["lookup_code"], lookup_code)
                self.assertEqual(len(st["data"]["reconciliations"]), 1)
                self.assertEqual(st["data"]["reconciliations"][0]["reconciliation_code"], rec_code)

                # Verify idempotency cache survived restart
                s_rep, rep = call(base2, "POST", "/api/v1/einvoice/tuition/issue", body=issue_body, headers=issue_hdr)
                self.assertEqual(s_rep, 200)
                self.assertEqual(rep["data"]["invoice_number"], inv_num)

                # Verify SHA-256 hash chain survived restart cleanly
                s_ver, ver = call(base2, "GET", "/api/v1/ap/audit-logs/verify-chain")
                self.assertEqual(s_ver, 200)
                self.assertEqual(ver["code"], "AUDIT_CHAIN_VALID")
                self.assertTrue(ver["data"]["valid"])
                self.assertEqual(ver["data"]["total_records"], 1)
            finally:
                srv2.shutdown()
                srv2.server_close()


if __name__ == "__main__":
    unittest.main()
