"""List GitHub releases or submit one existing ZIP to JetBrains Marketplace."""

import hashlib
import io
import json
import os
import re
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path
from urllib.request import Request, urlopen


PLUGIN = "com.github.shuryak.changelistbehavior"
NAME = "changelist-behavior"
VERSION = re.compile(r"(?:0|[1-9][0-9]*)(?:\.(?:0|[1-9][0-9]*)){2}")
MANUAL_SUBMISSIONS = {"0.0.1"}
REFRESH = "Refresh list"


class WorkflowError(Exception):
    """A safe message to show in Actions."""


class GitHub:
    def __init__(self):
        self.base = f"https://api.github.com/repos/{os.environ['GITHUB_REPOSITORY']}/"
        self.token = os.environ.pop("GITHUB_TOKEN")

    def get(self, endpoint, accept="application/vnd.github+json"):
        request = Request(self.base + endpoint, headers={"Accept": accept})
        # Release assets can redirect to a signed download URL on another host.
        request.add_unredirected_header("Authorization", f"Bearer {self.token}")
        return urlopen(request, timeout=60)

    def pages(self, endpoint):
        separator = "&" if "?" in endpoint else "?"
        page = 1
        while True:
            with self.get(f"{endpoint}{separator}per_page=100&page={page}") as response:
                yield json.load(response)
                if 'rel="next"' not in response.headers.get("Link", ""):
                    return
            page += 1


def marketplace(token, endpoint, *form):
    if not token or "\n" in token or "\r" in token:
        raise WorkflowError("Missing or invalid JETBRAINS_MARKETPLACE_TOKEN.")
    # Keep the token out of process arguments. Do not follow redirects or retry a POST.
    data = subprocess.check_output(
        ["curl", "-q", "--fail", "--silent", "--show-error", "--max-time", "120",
         "--header", "Accept: application/json", "--header", "@-", *form,
         f"https://plugins.jetbrains.com/api/{endpoint}"],
        input=f"Authorization: Bearer {token}\n".encode(),
    )
    return json.loads(data)


def marketplace_versions(token):
    # Same lookup as JetBrains/plugin-repository-rest-client's getPluginVersions.
    plugin = marketplace(token, f"plugins/intellij/{PLUGIN}")
    if plugin.get("xmlId") != PLUGIN or not isinstance(plugin.get("id"), int):
        raise WorkflowError("Marketplace returned an unexpected plugin.")
    updates = marketplace(token, f"plugins/{plugin['id']}/updateVersions")
    if not isinstance(updates, list) or any(not isinstance(u.get("version"), str) for u in updates):
        raise WorkflowError("Invalid Marketplace version list.")
    return {u["version"] for u in updates}


def candidates(github, token):
    tags = set(subprocess.check_output(
        ["git", "tag", "--merged", "HEAD", "--list", "release-*"], text=True
    ).splitlines())
    available = {}
    for page in github.pages("releases"):
        for release in page:
            tag = release["tag_name"]
            version = tag.removeprefix("release-")
            if (tag not in tags or release["draft"] or release["prerelease"]
                    or not VERSION.fullmatch(version) or version in MANUAL_SUBMISSIONS):
                continue
            assets = [a for a in release["assets"] if a["name"] == f"{NAME}-{version}.zip"
                      and a["state"] == "uploaded" and a["size"] > 0]
            if len(assets) == 1:
                available[version] = assets[0]

    if not available:
        return {}
    # Successful runs also cover updates still in review or not yet visible in the API.
    submitted = marketplace_versions(token)
    endpoint = "actions/workflows/marketplace.yml/runs?branch=main&event=workflow_dispatch&status=success"
    for page in github.pages(endpoint):
        for run in page["workflow_runs"]:
            title = run["display_title"]
            if title.startswith("Marketplace submit "):
                submitted.add(title.removeprefix("Marketplace submit "))
    return {v: asset for v, asset in available.items() if v not in submitted}


def release_zip(github, version, asset):
    with github.get(f"releases/assets/{int(asset['id'])}", "application/octet-stream") as response:
        data = response.read()
    digest = "sha256:" + hashlib.sha256(data).hexdigest()
    if len(data) != asset["size"] or digest != asset.get("digest"):
        raise WorkflowError("Release ZIP size or SHA-256 does not match the GitHub asset.")
    try:
        with zipfile.ZipFile(io.BytesIO(data)) as archive:
            jar = archive.read(f"{NAME}/lib/{NAME}-{version}.jar")
        with zipfile.ZipFile(io.BytesIO(jar)) as plugin:
            descriptor = ET.fromstring(plugin.read("META-INF/plugin.xml"))
    except (KeyError, ET.ParseError, zipfile.BadZipFile) as exc:
        raise WorkflowError("Invalid plugin ZIP, JAR or plugin.xml.") from exc
    if descriptor.findtext("id") != PLUGIN or descriptor.findtext("version") != version:
        raise WorkflowError("The plugin ID or version in plugin.xml does not match the selected release.")
    return data


def upload(token, version, data):
    with tempfile.TemporaryDirectory() as directory:
        path = Path(directory) / f"{NAME}-{version}.zip"
        path.write_bytes(data)
        try:
            result = marketplace(token, "updates/upload", "--form-string", f"xmlId={PLUGIN}",
                                 "--form-string", "family=intellij", "--form-string", "isHidden=false",
                                 "--form", f"file=@{path}")
        except (ValueError, subprocess.CalledProcessError) as exc:
            raise WorkflowError("Upload not confirmed. Check Marketplace before trying again.") from exc
    if not isinstance(result, dict) or result.get("version") != version or type(result.get("id")) is not int:
        raise WorkflowError("Unexpected upload response. Check Marketplace before trying again.")
    return result["id"]


def summary(message):
    print(message)
    with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as output:
        print(message, file=output)


def set_versions(versions):
    with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as output:
        print("versions=" + json.dumps(sorted(versions)), file=output)


def main():
    token = os.environ.pop("JETBRAINS_MARKETPLACE_TOKEN", "")
    version = os.environ.get("VERSION", "")
    submit = os.environ.get("SUBMIT", "false") == "true"
    if os.environ.get("GITHUB_REF") != "refs/heads/main" or os.environ.get("GITHUB_EVENT_NAME") != "workflow_dispatch":
        raise WorkflowError("Use a manual Marketplace run on main.")
    if version == REFRESH and submit:
        raise WorkflowError("Choose a release to submit, or turn Submit off to refresh the list.")
    if version != REFRESH and not VERSION.fullmatch(version):
        raise WorkflowError("Select an exact release version in X.Y.Z format.")
    if submit and os.environ.get("GITHUB_RUN_ATTEMPT") != "1":
        raise WorkflowError("Check Marketplace and start a new manual run instead of rerunning an upload.")

    github = GitHub()
    available = candidates(github, token)
    if version == REFRESH:
        set_versions(available)
        versions = sorted(available, key=lambda v: tuple(map(int, v.split("."))), reverse=True)
        summary("## Available Marketplace updates\n")
        if versions:
            repo = f"https://github.com/{os.environ['GITHUB_REPOSITORY']}"
            summary("| Version | GitHub release |\n| --- | --- |")
            summary("\n".join(f"| `{v}` | [release-{v}]({repo}/releases/tag/release-{v}) |" for v in versions))
            summary(f"\n[Open Marketplace]({repo}/actions/workflows/marketplace.yml) and choose **Run workflow** "
                    "on `main`. Select a version in the dropdown. Leave **Submit** off to verify the ZIP, "
                    "or enable it to submit for review.")
        else:
            summary("No unsubmitted GitHub releases with a plugin ZIP.")
        return
    if version not in available:
        raise WorkflowError("The release is missing, ineligible or already submitted.")
    data = release_zip(github, version, available[version])
    if not submit:
        summary(f"\nVerified `{NAME}-{version}.zip`. Nothing was uploaded.")
        return
    update_id = upload(token, version, data)
    summary(f"\nSubmitted **{version}** for review (update {update_id}). Stable publication follows approval.")
    set_versions(available.keys() - {version})


if __name__ == "__main__":
    try:
        main()
    except WorkflowError as error:
        sys.exit(f"::error::{error}")
    except (ValueError, OSError, KeyError, AttributeError, TypeError, subprocess.CalledProcessError):
        # Never print a service response, authorization header or subprocess arguments.
        sys.exit("::error::Check GitHub and Marketplace access and the release ZIP.")
