"""Check the preview's optional operations against two released Hermes schemas.

Run with python3 design/check_gateway.py. Pass a directory containing 1.0.3.json
and 1.0.8.json to use downloaded OpenRPC files instead of reading GitHub.
"""
import json
from pathlib import Path
import sys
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
    schemas = contract["components"]["schemas"]
    methods = {item["name"]: item for item in contract["methods"]}
    for method, fields in FIELDS.items():
        ref = methods[method]["params"][0]["schema"]["$ref"]
        params = schemas[ref.split("/")[-1]]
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
        if not fields <= schemas[schema]["properties"].keys():
            raise ValueError(f"Unexpected {schema} fields")
    for schema, choices in {
        "CronAction": {"list", "pause", "resume", "remove"}, "SkillsAction": {"list"}, "ApprovalChoice": {"once", "deny"}
    }.items():
        if not choices <= set(schemas[schema]["enum"]):
            raise ValueError(f"Unexpected {schema} options")


if __name__ == "__main__":
    for version in ["1.0.3", "1.0.8"]:
        if len(sys.argv) > 1:
            source = (Path(sys.argv[1]) / f"{version}.json").read_bytes()
        else:
            url = (f"https://raw.githubusercontent.com/NousResearch/hermes-agent/v{version}/"
                   "apps/shared/src/gateway-contract.openrpc.json")
            with urlopen(url, timeout=20) as response:
                source = response.read()
        check(json.loads(source))
        print(f"Hermes {version} preview schema checks passed")
