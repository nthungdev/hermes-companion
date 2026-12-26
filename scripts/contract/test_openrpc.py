"""Tests for openrpc.py drift classification. Run: python3 -m unittest discover -s scripts/contract"""

import contextlib
import copy
import importlib.util
import io
import json
import tempfile
import unittest
from pathlib import Path

_spec = importlib.util.spec_from_file_location("openrpc", Path(__file__).with_name("openrpc.py"))
openrpc = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(openrpc)


def contract(params: dict) -> dict:
    return {
        "info": {"version": "1"},
        "methods": [{"name": "session.interrupt", "params": [{"schema": {"$ref": "#/components/schemas/P"}}],
                     "result": {"schema": {"type": "object"}}}],
        "x-canonical-methods": [],
        "x-server-requests": [],
        "x-notifications": [],
        "components": {"schemas": {"P": params}},
    }


BASE = {"type": "object", "additionalProperties": False, "required": ["session_id"],
        "properties": {"session_id": {"type": "string"}}}


class DriftTest(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.addCleanup(self.dir.cleanup)
        self.pinned = Path(self.dir.name) / "pinned.json"
        old = contract(BASE)
        schema = openrpc.watched_schema(old, "method/session.interrupt")
        self.pinned.write_text(json.dumps({
            "source": {"tag": "v1.0.3", "sha256": "0"},
            "info": old["info"],
            "names": {openrpc.SECTIONS[s]: sorted(openrpc.entries(old, s)) for s in openrpc.SECTIONS},
            "watched": {"method/session.interrupt": {"app": True, "sha256": openrpc.digest(schema), **schema}},
        }))
        self.original = openrpc.PINNED
        openrpc.PINNED = self.pinned
        self.addCleanup(setattr, openrpc, "PINNED", self.original)

    def run_drift(self, params: dict, mode: str, drop: bool = False) -> tuple[int, str]:
        new = contract(params)
        if drop:
            new["methods"] = []
        source = Path(self.dir.name) / "new.json"
        source.write_text(json.dumps(new))
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            code = openrpc.drift("test", mode, str(source))
        return code, out.getvalue()

    def test_added_optional_property_is_compatible(self):
        params = copy.deepcopy(BASE)
        params["properties"]["resume"] = {"type": "boolean"}
        code, out = self.run_drift(params, "fail")
        self.assertEqual(0, code)
        self.assertIn("added optional fields", out)

    def test_new_required_property_fails_in_fail_mode(self):
        params = copy.deepcopy(BASE)
        params["properties"]["generation"] = {"type": "integer"}
        params["required"].append("generation")
        self.assertEqual(1, self.run_drift(params, "fail")[0])

    def test_warn_mode_never_fails(self):
        code, out = self.run_drift(BASE, "warn", drop=True)
        self.assertEqual(0, code)
        self.assertIn("is gone", out)

    def test_removed_name_fails_in_fail_mode(self):
        self.assertEqual(1, self.run_drift(BASE, "fail", drop=True)[0])

    def test_a_property_named_description_is_kept(self):
        schema = {"type": "object", "description": "docs", "properties": {"description": {"type": "string", "title": "T"}}}
        self.assertEqual({"type": "object", "properties": {"description": {"type": "string"}}}, openrpc.resolve(schema, {}))

    def test_changed_type_is_drift(self):
        params = copy.deepcopy(BASE)
        params["properties"]["session_id"] = {"type": "integer"}
        self.assertEqual(1, self.run_drift(params, "fail")[0])


class ApprovalTest(unittest.TestCase):
    """The approval request as pinned from the real contract: the drift that shipped in 1.1.0 must fail again."""

    def check_drift(self, pinned: Path, change) -> int:
        with tempfile.TemporaryDirectory() as directory:
            pin = json.loads(pinned.read_text())
            key = "server_request/approval"
            pin["watched"] = {key: pin["watched"][key]}
            local = Path(directory) / "pin.json"
            local.write_text(json.dumps(pin))
            entry = copy.deepcopy(pin["watched"][key])
            change(entry)
            source = Path(directory) / "gateway.json"
            source.write_text(json.dumps({
                "info": pin["info"],
                "x-server-requests": [{"name": "approval", "params": [{"schema": entry["params"]}],
                                       "result": {"schema": entry["result"]}}],
            }))
            original, openrpc.PINNED = openrpc.PINNED, local
            try:
                with contextlib.redirect_stdout(io.StringIO()):
                    return openrpc.drift("test", "fail", str(source))
            finally:
                openrpc.PINNED = original

    @staticmethod
    def kinds(entry: dict) -> list:
        return entry["params"]["properties"]["kind"]["anyOf"][0]["enum"]

    def test_unchanged_is_not_drift(self):
        self.assertEqual(0, self.check_drift(openrpc.PINNED, lambda entry: None))

    def test_new_approval_kind_is_drift(self):
        self.assertEqual(1, self.check_drift(openrpc.PINNED, lambda entry: self.kinds(entry).append("payment")))

    def test_the_kinds_added_in_110_are_drift_from_the_minimum(self):
        self.assertEqual(1, self.check_drift(
            openrpc.MINIMUM, lambda entry: self.kinds(entry).extend(["schedule", "schedule_edit"])))

    def test_new_choice_is_drift(self):
        self.assertEqual(1, self.check_drift(
            openrpc.PINNED, lambda entry: entry["result"]["properties"]["choice"]["enum"].append("later")))


if __name__ == "__main__":
    unittest.main()
