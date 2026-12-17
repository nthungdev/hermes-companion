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

    def test_changed_type_is_drift(self):
        params = copy.deepcopy(BASE)
        params["properties"]["session_id"] = {"type": "integer"}
        self.assertEqual(1, self.run_drift(params, "fail")[0])


if __name__ == "__main__":
    unittest.main()
