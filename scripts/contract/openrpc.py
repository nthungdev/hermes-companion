#!/usr/bin/env python3
"""Pin the Hermes gateway OpenRPC contract and check upstream for drift.

The app talks to `/api/ws` with the `hermes-gateway-v1` JSON-RPC contract. Upstream publishes it as
`apps/shared/src/gateway-contract.openrpc.json` in NousResearch/hermes-agent. The pinned copy in
`contract/v1/openrpc-pinned.json` holds every name in the contract
and the resolved schema of each watched name: the names the app uses, and the names the `v1` dialect
will use. The JVM test `ContractFixturesTest` validates the recorded fixtures against those schemas.

Subcommands:

  pin    Download the contract at --ref (a tag) and rewrite the pinned file.
  drift  Compare the pinned file with the contract at --ref, or the latest release when omitted.
         A watched name that is missing upstream or whose schema changed is drift. A change that
         only adds optional properties or the supported prompt cancellation status is compatible.

Drift mode (--mode, or the CONTRACT_DRIFT_MODE environment variable):

  warn   Print GitHub `::warning::` annotations and exit 0. The default for local runs.
  fail   Print `::error::` annotations and exit 1 on drift. The CI workflow sets this.

A failed download is never drift: the script prints a warning and exits 0 in both modes, so a
GitHub outage cannot fail the build. Only the Python standard library is used.
"""

from __future__ import annotations

import argparse
import copy
import hashlib
import json
import os
import sys
import urllib.error
import urllib.request
from pathlib import Path

REPO = "NousResearch/hermes-agent"
CONTRACT_PATH = "apps/shared/src/gateway-contract.openrpc.json"
ROOT = Path(__file__).resolve().parents[2]
PINNED = ROOT / "contract/v1/openrpc-pinned.json"

# Contract sections, keyed by the short prefix used in watched names.
SECTIONS = {
    "method": "methods",
    "canonical": "x-canonical-methods",
    "server_request": "x-server-requests",
    "notification": "x-notifications",
}

# Names the app uses today (marked "calls" in the endpoint reference), then the names the v1
# dialect adds. A name both in `methods` and `x-canonical-methods` is served on `/api/ws` from
# `methods`; `runtime.describe` exists only as a canonical method.
WATCHED_APP = [
    "method/client.capabilities",
    "canonical/runtime.describe",
    "method/session.list",
    "method/session.create",
    "method/session.events.since",
    "method/prompt.submit",
    "server_request/approval",
    "notification/gateway.ready",
    "notification/approval.cancelled",
]
WATCHED_V1 = [
    "method/session.interrupt",
    "method/approval.respond",
    "method/approval.pending",
    "method/gateway.capabilities",
    "notification/message.start",
    "notification/message.delta",
    "notification/message.interim",
    "notification/message.complete",
    "notification/tool.start",
    "notification/tool.progress",
    "notification/tool.complete",
    "notification/status.update",
    "notification/error",
    "notification/request.cancel",
    "method/cron.manage",
    "method/file.attach",
    "method/skills.manage",
    "method/connectors.list",
]
# A gateway with a session authority checks session verbs against these canonical shapes instead of
# the `methods` ones (tui_gateway/ws.py routes them to the authority).
WATCHED_AUTHORITY = [
    "canonical/session.create",
    "canonical/session.resume",
    "canonical/session.list",
    "canonical/session.events.since",
    "canonical/session.interrupt",
    "canonical/prompt.submit",
    "canonical/image.attach_bytes",
]


def log(kind: str, message: str) -> None:
    """Print a GitHub annotation (`kind` is notice, warning or error); plain text elsewhere."""
    print(f"::{kind}::{message}" if os.environ.get("GITHUB_ACTIONS") else f"{kind}: {message}")


def http_get(url: str) -> bytes:
    request = urllib.request.Request(url, headers={"User-Agent": "contract-drift-check"})
    token = os.environ.get("GITHUB_TOKEN")
    if token and url.startswith("https://api.github.com/"):
        request.add_header("Authorization", f"Bearer {token}")
    with urllib.request.urlopen(request, timeout=30) as response:
        return response.read()


def latest_tag() -> str:
    release = json.loads(http_get(f"https://api.github.com/repos/{REPO}/releases/latest"))
    return release["tag_name"]


def tag_commit(tag: str) -> str:
    ref = json.loads(http_get(f"https://api.github.com/repos/{REPO}/git/ref/tags/{tag}"))["object"]
    if ref["type"] == "tag":  # annotated tag: follow it to the commit
        ref = json.loads(http_get(ref["url"]))["object"]
    return ref["sha"]


def fetch_contract(ref: str) -> bytes:
    return http_get(f"https://raw.githubusercontent.com/{REPO}/{ref}/{CONTRACT_PATH}")


def resolve(schema, components: dict, stack: tuple = ()):
    """Inline every `$ref` and drop `title` and `description`, which carry no wire meaning."""
    if isinstance(schema, dict):
        if "$ref" in schema:
            name = schema["$ref"].rsplit("/", 1)[-1]
            if name in stack:
                return {"$ref": name}
            return resolve(components[name], components, stack + (name,))
        return {k: resolve(v, components, stack) for k, v in schema.items() if k not in ("title", "description")}
    if isinstance(schema, list):
        return [resolve(v, components, stack) for v in schema]
    return schema


def entries(contract: dict, section: str) -> dict:
    return {entry["name"]: entry for entry in contract.get(SECTIONS[section], [])}


def watched_schema(contract: dict, key: str) -> dict | None:
    section, name = key.split("/", 1)
    entry = entries(contract, section).get(name)
    if entry is None:
        return None
    components = contract.get("components", {}).get("schemas", {})
    params = entry.get("params") or []
    out = {"params": resolve(params[0]["schema"], components) if params else None}
    if section != "notification":
        result = entry.get("result")
        out["result"] = resolve(result["schema"], components) if result else None
    return out


def digest(value) -> str:
    return hashlib.sha256(json.dumps(value, sort_keys=True, separators=(",", ":")).encode()).hexdigest()


def without_added_optionals(new, old):
    """[new] minus the optional properties [old] does not have, so an additive change compares equal."""
    if isinstance(new, dict) and isinstance(old, dict):
        out = {}
        for key, value in new.items():
            if key == "properties" and isinstance(value, dict) and isinstance(old.get("properties"), dict):
                required = set(new.get("required") or [])
                out[key] = {
                    name: without_added_optionals(schema, old["properties"].get(name))
                    for name, schema in value.items()
                    if name in old["properties"] or name in required
                }
            else:
                out[key] = without_added_optionals(value, old.get(key))
        return out
    if isinstance(new, list) and isinstance(old, list) and len(new) == len(old):
        return [without_added_optionals(n, o) for n, o in zip(new, old)]
    return new


def adds_prompt_cancellation(key: str, old: dict, new: dict) -> bool:
    """V1Dialect handles the 1.0.8 cancellation before message.start. Check the whole method."""
    if key != "method/prompt.submit":
        return False
    expected = copy.deepcopy(old)
    try:
        statuses = expected["result"]["properties"]["status"]["anyOf"][0]["enum"]
    except (KeyError, IndexError, TypeError):
        return False
    if statuses != ["streaming", "queued", "steered", "redirected"]:
        return False
    statuses.append("cancelled")
    return digest(new) == digest(expected)


def pin(ref: str) -> None:
    raw = fetch_contract(ref)
    contract = json.loads(raw)
    watched = {}
    for key in WATCHED_APP + WATCHED_V1 + WATCHED_AUTHORITY:
        schema = watched_schema(contract, key)
        if schema is None:
            sys.exit(f"{key} is not in the contract at {ref}")
        watched[key] = {"app": key in WATCHED_APP, "sha256": digest(schema), **schema}
    pinned = {
        "source": {
            "repo": REPO,
            "tag": ref,
            "commit": tag_commit(ref),
            "path": CONTRACT_PATH,
            "sha256": hashlib.sha256(raw).hexdigest(),
        },
        "info": contract["info"],
        "names": {SECTIONS[section]: sorted(entries(contract, section)) for section in SECTIONS},
        "watched": watched,
    }
    PINNED.parent.mkdir(parents=True, exist_ok=True)
    PINNED.write_text(json.dumps(pinned, indent=1, sort_keys=False) + "\n")
    print(f"Pinned {len(watched)} watched names from {REPO}@{ref} to {PINNED.relative_to(ROOT)}")


def drift(ref: str | None, mode: str, source_file: str | None) -> int:
    pinned = json.loads(PINNED.read_text())
    pinned_tag = pinned["source"]["tag"]
    try:
        if source_file:
            raw, ref = Path(source_file).read_bytes(), ref or "local file"
        else:
            ref = ref or latest_tag()
            raw = fetch_contract(ref)
        contract = json.loads(raw)
    except (urllib.error.URLError, TimeoutError, KeyError, ValueError) as e:
        log("warning", f"Contract drift check skipped: could not read the contract ({e}).")
        return 0
    if hashlib.sha256(raw).hexdigest() == pinned["source"]["sha256"]:
        log("notice", f"Gateway contract at {ref} is identical to the pinned {pinned_tag}.")
        return 0

    problems, additive = [], []
    if contract.get("info", {}).get("version") != pinned["info"]["version"]:
        problems.append(
            f"contract info.version changed from {pinned['info']['version']} to {contract.get('info', {}).get('version')}"
        )
    for key, entry in pinned["watched"].items():
        schema = watched_schema(contract, key)
        use = "used by the app" if entry["app"] else "read by the v1 dialect"
        if schema is None:
            problems.append(f"{key} ({use}) is gone")
        elif digest(schema) != entry["sha256"]:
            changed = [part for part in schema if digest(schema[part]) != digest(entry.get(part))]
            parts = " and ".join(changed)
            old = {part: entry.get(part) for part in schema}
            normalized = without_added_optionals(schema, old)
            if digest(normalized) == digest(old):
                additive.append(f"{key} ({use}) added optional fields to its {parts} schema")
            elif adds_prompt_cancellation(key, old, normalized):
                additive.append(f"{key} ({use}) now supports the cancelled result status")
            else:
                problems.append(f"{key} ({use}) changed its {parts} schema")

    added = {s: sorted(set(entries(contract, s)) - set(pinned["names"][SECTIONS[s]])) for s in SECTIONS}
    removed = {s: sorted(set(pinned["names"][SECTIONS[s]]) - set(entries(contract, s))) for s in SECTIONS}
    summary = ", ".join(
        f"{SECTIONS[s]} +{len(added[s])}/-{len(removed[s])}" for s in SECTIONS if added[s] or removed[s]
    )
    if summary:
        log("notice", f"Contract at {ref} vs pinned {pinned_tag}: {summary} (unwatched names only matter if the app starts using them).")

    for change in additive:
        log("notice", f"Compatible contract change ({pinned_tag} -> {ref}): {change}")
    if not problems:
        log("notice", f"No drift in the watched names between pinned {pinned_tag} and {ref}.")
        return 0
    kind = "error" if mode == "fail" else "warning"
    for problem in problems:
        log(kind, f"Gateway contract drift ({pinned_tag} -> {ref}): {problem}")
    if mode == "fail":
        return 1
    log("warning", "Drift mode is warn, so the build continues. Set CONTRACT_DRIFT_MODE=fail to fail it.")
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = parser.add_subparsers(dest="command", required=True)
    p = sub.add_parser("pin", help="rewrite the pinned contract from a tag")
    p.add_argument("--ref", required=True, help="upstream tag, for example v1.0.3")
    d = sub.add_parser("drift", help="compare the pinned contract with upstream")
    d.add_argument("--ref", help="upstream tag or branch; default: the latest release")
    d.add_argument("--mode", choices=["warn", "fail"], default=os.environ.get("CONTRACT_DRIFT_MODE", "warn"))
    d.add_argument("--source-file", help="compare with a local contract file instead of downloading")
    args = parser.parse_args()
    if args.command == "drift" and args.mode not in ("warn", "fail"):
        parser.error(f"CONTRACT_DRIFT_MODE must be warn or fail, not {args.mode!r}")
    if args.command == "pin":
        pin(args.ref)
        return 0
    return drift(args.ref, args.mode, args.source_file)


if __name__ == "__main__":
    sys.exit(main())
