"""Check the preview's optional operations against two released Hermes schemas.

Run with python3 design/check_gateway.py. Pass a directory containing 1.0.3.json
and 1.0.8.json to use downloaded OpenRPC files instead of reading GitHub.
"""
import json
from pathlib import Path
import sys
from urllib.error import URLError
from urllib.request import urlopen

# The prototype simulates these operations without contacting a gateway.
FIELDS = {
    "projects.list": {"profile"},
    "projects.project_sessions": {"project_id"},
    "cron.manage": {"action", "name", "include_disabled"},
    "skills.manage": {"action"},
    "connectors.list": {"owner"},
    "image.attach_bytes": {"session_id", "content_base64", "filename"},
    "file.attach": {"session_id", "data_url", "name"},
    "approval.pending": {"session_id"},
    "prompt.submit": {"session_id", "text"},
    "session.interrupt": {"session_id"},
}


def check(contract):
    schemas = contract.get("components", {}).get("schemas")
    methods_list = contract.get("methods")
    if not isinstance(schemas, dict) or not isinstance(methods_list, list):
        raise ValueError("Contract is missing components.schemas or methods")
    methods = {item["name"]: item for item in methods_list}
    for method, fields in FIELDS.items():
        if method not in methods:
            raise ValueError(f"Missing method {method}")
        ref = methods[method]["params"][0]["schema"]["$ref"]
        schema_name = ref.split("/")[-1]
        if schema_name not in schemas:
            raise ValueError(f"Missing schema {schema_name} for {method}")
        params = schemas[schema_name]
        missing = fields - params["properties"].keys()
        if missing:
            raise ValueError(f"{method} missing {missing}")
    for schema, fields in {
        "CanonicalCreateParams": {"cwd", "cwd_explicit", "project_id"},
        "SessionMutateParams": {"session_id", "request_id", "expected_revision", "operation", "payload"},
        "ToolStartPayload": {"tool_id", "name"},
        "ToolCompletePayload": {"tool_id", "name", "summary", "result"},
        "CronJobRow": {"job_id", "name", "schedule", "next_run_at", "enabled"},
        "SessionOwner": {"type", "session_id"},
        "ApprovalRequestParams": {"request_id", "session_id", "choices", "tool_name"},
        "SkillsManageResult": {"skills"},
        "ConnectorsListResult": {"available", "connectors"},
    }.items():
        if schema not in schemas:
            raise ValueError(f"Missing schema {schema}")
        if not fields <= schemas[schema]["properties"].keys():
            raise ValueError(f"Unexpected {schema} fields")
    for schema, choices in {
        "CronAction": {"list", "pause", "resume", "remove"}, "SkillsAction": {"list"}, "ApprovalChoice": {"once", "deny"}
    }.items():
        if schema not in schemas:
            raise ValueError(f"Missing schema {schema}")
        if not choices <= set(schemas[schema]["enum"]):
            raise ValueError(f"Unexpected {schema} options")


if __name__ == "__main__":
    for version in ["1.0.3", "1.0.8"]:
        if len(sys.argv) > 1:
            source = (Path(sys.argv[1]) / f"{version}.json").read_bytes()
        else:
            url = (f"https://raw.githubusercontent.com/NousResearch/hermes-agent/v{version}/"
                   "apps/shared/src/gateway-contract.openrpc.json")
            try:
                with urlopen(url, timeout=20) as response:
                    source = response.read()
            except (URLError, TimeoutError, OSError) as exc:
                raise SystemExit(
                    f"Failed to fetch Hermes {version} schema from {url}: {exc}. "
                    "Pass a local directory containing 1.0.3.json and 1.0.8.json to run offline."
                ) from exc
        try:
            check(json.loads(source))
        except (json.JSONDecodeError, KeyError, ValueError) as exc:
            raise SystemExit(f"Hermes {version} preview schema check failed: {exc}") from exc
        print(f"Hermes {version} preview schema checks passed")
