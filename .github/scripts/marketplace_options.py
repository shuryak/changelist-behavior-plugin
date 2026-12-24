"""Update only the generated choices of the manual Marketplace workflow."""

import base64
import json
import os
import re
import subprocess
import sys
from urllib.error import HTTPError
from urllib.request import Request, urlopen

from marketplace import MANUAL_SUBMISSIONS, VERSION, WorkflowError, summary


WORKFLOW = ".github/workflows/marketplace.yml"
BEGIN = "          # BEGIN marketplace versions\n"
END = "          # END marketplace versions\n"
MESSAGE = "Update Marketplace versions [skip ci]"


def render(source, mode, values):
    if source.count(BEGIN) != 1 or source.count(END) != 1 or source.index(BEGIN) >= source.index(END):
        raise WorkflowError("Missing or duplicate Marketplace version markers.")
    prefix, block = source.split(BEGIN)
    current, suffix = block.split(END)
    versions = set(values)
    for line in current.splitlines():
        option = re.fullmatch(rf"          - '({VERSION.pattern})'", line)
        if not option:
            raise WorkflowError("Unexpected content in the generated version list.")
        if mode == "add":
            versions.add(option[1])
    if any(not VERSION.fullmatch(v) for v in versions):
        raise WorkflowError("Invalid Marketplace version.")
    versions.difference_update(MANUAL_SUBMISSIONS)
    ordered = sorted(versions, key=lambda v: tuple(map(int, v.split("."))), reverse=True)
    return prefix + BEGIN + "".join(f"          - '{v}'\n" for v in ordered) + END + suffix


def update(mode):
    token = os.environ.pop("GH_MARKETPLACE_WORKFLOW_PAT", "")
    if os.environ.get("GITHUB_REF") != "refs/heads/main" or os.environ.get("GITHUB_EVENT_NAME") != "workflow_dispatch":
        raise WorkflowError("The dropdown can only be updated from a manual run on main.")
    if mode == "add":
        versions = [os.environ["VERSION"]]
    elif mode == "sync":
        versions = json.loads(os.environ["VERSIONS"])
        if not isinstance(versions, list):
            raise WorkflowError("Expected a list of Marketplace versions.")
    else:
        raise WorkflowError("Unknown dropdown update mode.")

    # Use the committed blob for both the source and the optimistic concurrency check.
    # A concurrent edit of this workflow must never be overwritten.
    blob = subprocess.check_output(["git", "rev-parse", f"HEAD:{WORKFLOW}"], text=True).strip()
    source = subprocess.check_output(["git", "cat-file", "blob", blob]).decode()
    updated = render(source, mode, versions)
    if source == updated:
        summary("Marketplace version choices are up to date.")
        return
    if not token:
        raise WorkflowError("Set the GH_MARKETPLACE_WORKFLOW_PAT repository secret.")
    body = {
        "message": MESSAGE,
        "branch": "main",
        "sha": blob,
        "content": base64.b64encode(updated.encode()).decode(),
    }
    repo = os.environ["GITHUB_REPOSITORY"]
    request = Request(f"https://api.github.com/repos/{repo}/contents/{WORKFLOW}",
                      method="PUT", data=json.dumps(body).encode(),
                      headers={"Content-Type": "application/json", "Accept": "application/vnd.github+json"})
    request.add_unredirected_header("Authorization", f"Bearer {token}")
    with urlopen(request, timeout=60) as response:
        if response.status != 200:
            raise WorkflowError("Unexpected response when saving Marketplace versions.")
    summary("Updated the Marketplace version dropdown on `main`.")


if __name__ == "__main__":
    try:
        update(sys.argv[1])
    except (WorkflowError, OSError, ValueError, KeyError, TypeError, subprocess.CalledProcessError) as error:
        if isinstance(error, HTTPError):
            reason = f"GitHub returned HTTP {error.code}. Check PAT permissions and main branch rules."
        elif isinstance(error, WorkflowError):
            reason = str(error)
        else:
            reason = "Could not save the Marketplace workflow."
        message = f"{reason} Run Marketplace with **Refresh list** and **Submit** off to retry."
        summary(message)
        sys.exit(f"::warning::{message}")
