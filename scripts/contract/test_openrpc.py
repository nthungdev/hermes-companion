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


class PromptSubmitTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.source = Path(directory.name) / "gateway.json"
        pinned = json.loads(openrpc.PINNED.read_text())
        key = "method/prompt.submit"
        entry = pinned["watched"][key]
        pinned["watched"] = {key: entry}
        fixture = openrpc.PINNED.parent / "compat/prompt.submit-cancelled.json"
        self.addCleanup(setattr, openrpc, "PINNED", openrpc.PINNED)
        openrpc.PINNED = Path(directory.name) / "pin.json"
        openrpc.PINNED.write_text(json.dumps(pinned))

        self.params = entry["params"]
        self.result = entry["result"]
        self.statuses = self.result["properties"]["status"]["anyOf"][0]["enum"]
        self.statuses.append(json.loads(fixture.read_text())["result"]["status"])
        self.params["properties"]["goal_resume"] = {"anyOf": [{"type": "string"}, {"type": "null"}], "default": None}
        self.gateway = {
            "info": pinned["info"],
            "methods": [{"name": "prompt.submit", "params": [{"schema": self.params}],
                         "result": {"schema": self.result}}],
        }

    def check_drift(self):
        self.source.write_text(json.dumps(self.gateway))
        with contextlib.redirect_stdout(io.StringIO()):
            return openrpc.drift("test", "fail", str(self.source))

    def test_cancelled_and_optional_params_are_compatible(self):
        self.assertEqual(0, self.check_drift())

    def test_new_properties_inside_status_branch_are_drift(self):
        branch = self.result["properties"]["status"]["anyOf"][0]
        branch["properties"] = {"reason": {"type": "string"}}
        with self.subTest(status="with cancellation"):
            self.assertEqual(1, self.check_drift())
        self.statuses.pop()
        with self.subTest(status="original enum"):
            self.assertEqual(1, self.check_drift())

    def test_unknown_status_fails(self):
        self.statuses.append("paused")
        self.assertEqual(1, self.check_drift())

    def test_removed_status_fails(self):
        self.statuses.remove("queued")
        self.assertEqual(1, self.check_drift())

    def test_cancelled_does_not_mask_required_params(self):
        self.params["required"].append("goal_resume")
        self.assertEqual(1, self.check_drift())

    def test_cancelled_does_not_mask_result_changes(self):
        self.result["properties"]["user_row_id"] = {"type": "string"}
        self.assertEqual(1, self.check_drift())

    def test_other_methods_do_not_inherit_cancellation(self):
        old = json.loads(openrpc.PINNED.read_text())["watched"]["method/prompt.submit"]
        self.assertFalse(openrpc.adds_prompt_cancellation(
            "canonical/prompt.submit", {"result": old["result"]}, {"result": self.result},
        ))


if __name__ == "__main__":
    unittest.main()
