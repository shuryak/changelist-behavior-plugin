"""Offline checks. Replace GitHub HTTP requests, git and curl before running any workflow logic."""

import base64
import hashlib
import io
import json
import os
import subprocess
import sys
import tempfile
import unittest
import zipfile
from contextlib import redirect_stdout
from pathlib import Path
from unittest.mock import patch
from urllib.parse import parse_qs, urlsplit

SCRIPTS = Path(__file__).resolve().parents[1] / "scripts"
sys.path.insert(0, str(SCRIPTS))
import marketplace as mp
import marketplace_options as options


def archive(name, content):
    buffer = io.BytesIO()
    with zipfile.ZipFile(buffer, "w") as z:
        z.writestr(name, content)
    return buffer.getvalue()


def plugin_zip(version, plugin_id=mp.PLUGIN, xml_version=None):
    xml = f"<idea-plugin><id>{plugin_id}</id><version>{xml_version or version}</version></idea-plugin>"
    jar = archive("META-INF/plugin.xml", xml)
    return archive(f"{mp.NAME}/lib/{mp.NAME}-{version}.jar", jar)


class MarketplaceTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.summary = Path(tmp.name) / "summary"
        self.output = Path(tmp.name) / "output"
        self.versions = ["0.0.1", "0.0.2", "0.0.3", "0.1.2", "0.1.10"]
        self.tags = set(self.versions)
        self.releases = []
        self.assets = {}
        self.submitted = [{"version": "0.0.2"}]
        self.runs = ["Marketplace submit 0.0.3"]
        self.uploads = []
        self.upload_response = None
        self.token = "dummy-test-token"
        self.github_token = "dummy-github-token"
        for n, v in enumerate(self.versions, 1):
            data = plugin_zip(v)
            self.assets[n] = data
            asset = {"name": f"{mp.NAME}-{v}.zip", "state": "uploaded", "size": len(data), "id": n,
                     "digest": "sha256:" + hashlib.sha256(data).hexdigest()}
            self.releases.append({"tag_name": "release-" + v, "draft": False, "prerelease": False, "assets": [asset]})

    def get(self, request, timeout):
        self.assertEqual(request.get_method(), "GET")
        self.assertEqual(request.get_header("Authorization"), "Bearer " + self.github_token)
        self.assertNotIn("Authorization", request.headers)  # Never forward the token on redirects.
        url = urlsplit(request.full_url)
        self.assertEqual(url.netloc, "api.github.com")
        self.assertTrue(url.path.startswith("/repos/example/plugin/"))
        if "/releases/assets/" in url.path:
            self.assertEqual(request.get_header("Accept"), "application/octet-stream")
            return io.BytesIO(self.assets[int(url.path.split("/")[-1])])

        query = parse_qs(url.query)
        self.assertEqual(query["per_page"], ["100"])
        page = int(query["page"][0])
        self.assertIn(page, (1, 2))
        if url.path.endswith("/releases"):
            data = self.releases[:3] if page == 1 else self.releases[3:]
        else:
            self.assertTrue(url.path.endswith("/actions/workflows/marketplace.yml/runs"))
            self.assertEqual(query["status"], ["success"])
            titles = ["Marketplace candidates"] if page == 1 else self.runs
            data = {"workflow_runs": [{"display_title": title} for title in titles]}
        response = io.BytesIO(json.dumps(data).encode())
        response.headers = {"Link": '<https://api.github.com/next>; rel="next"'} if page == 1 else {}
        return response

    def command(self, args, **kwargs):
        self.assertNotIn("GITHUB_TOKEN", os.environ)
        self.assertNotIn("JETBRAINS_MARKETPLACE_TOKEN", os.environ)
        self.assertNotIn(self.token, " ".join(args))
        if args[0] == "git":
            self.assertIn("--merged", args)
            return "\n".join("release-" + v for v in self.tags)
        self.assertEqual(args[0], "curl")
        self.assertEqual(kwargs["input"], f"Authorization: Bearer {self.token}\n".encode())
        self.assertIn("@-", args)
        if args[-1].endswith("/plugins/intellij/" + mp.PLUGIN):
            return json.dumps({"id": 42, "xmlId": mp.PLUGIN}).encode()
        if args[-1].endswith("/plugins/42/updateVersions"):
            return json.dumps(self.submitted).encode()
        self.assertEqual(args[-1], "https://plugins.jetbrains.com/api/updates/upload")
        self.assertIn("xmlId=" + mp.PLUGIN, args)
        self.assertIn("family=intellij", args)
        self.assertIn("isHidden=false", args)
        self.assertFalse(any(a.startswith("channel=") for a in args))
        path = Path(args[args.index("--form") + 1].removeprefix("file=@"))
        self.uploads.append((path.name, path.read_bytes()))
        if self.upload_response is not None:
            return self.upload_response
        return json.dumps({"id": 123, "version": os.environ["VERSION"]}).encode()

    def workflow(self, version=mp.REFRESH, submit=False, **extra):
        self.output.unlink(missing_ok=True)
        env = dict(GITHUB_REF="refs/heads/main", GITHUB_EVENT_NAME="workflow_dispatch", GITHUB_RUN_ATTEMPT="1",
                   GITHUB_OUTPUT=str(self.output),
                   GITHUB_REPOSITORY="example/plugin", GITHUB_TOKEN=self.github_token, GITHUB_STEP_SUMMARY=str(self.summary),
                   JETBRAINS_MARKETPLACE_TOKEN=self.token, VERSION=version, SUBMIT=str(submit).lower())
        with patch.dict(os.environ, {**env, **extra}, clear=True), redirect_stdout(io.StringIO()) as output, \
                patch.object(mp, "urlopen", side_effect=self.get), \
                patch.object(subprocess, "check_output", side_effect=self.command):
            mp.main()
        self.assertNotIn(self.token, output.getvalue())
        self.assertNotIn(self.github_token, output.getvalue())
        return output.getvalue()

    def test_list_preview_and_submit(self):
        self.workflow()
        summary = self.summary.read_text()
        versions = [line.split("|")[1].strip() for line in summary.splitlines() if line.startswith("| `")]
        self.assertEqual(versions, ["`0.1.10`", "`0.1.2`"])
        self.assertEqual(json.loads(self.output.read_text().removeprefix("versions=")), ["0.1.10", "0.1.2"])
        self.assertIn("https://github.com/example/plugin/actions/workflows/marketplace.yml", summary)
        self.assertIn("Nothing was uploaded", self.workflow("0.1.2"))
        self.assertFalse(self.output.exists())
        self.assertEqual(self.uploads, [])
        self.workflow("0.1.2", True)
        self.assertEqual(self.uploads, [("changelist-behavior-0.1.2.zip", self.assets[4])])
        self.assertIn("update 123", self.summary.read_text())
        self.assertEqual(json.loads(self.output.read_text().removeprefix("versions=")), ["0.1.10"])
        self.runs.append("Marketplace submit 0.1.2")
        with self.assertRaises(mp.WorkflowError):
            self.workflow("0.1.2", True)
        self.assertEqual(len(self.uploads), 1)

    def test_no_candidates(self):
        self.releases[1]["prerelease"] = True
        self.releases[2]["draft"] = True
        self.releases[3]["assets"] = []
        self.tags.remove("0.1.10")
        self.assertIn("No unsubmitted", self.workflow(JETBRAINS_MARKETPLACE_TOKEN=""))
        self.assertEqual(self.output.read_text(), "versions=[]\n")
        self.assertEqual(self.uploads, [])

    def test_incomplete_history_blocks_submission(self):
        get = self.get

        def fail_second_page(request, timeout):
            if "/runs?" in request.full_url and "page=2" in request.full_url:
                raise OSError("GitHub unavailable")
            return get(request, timeout)

        with patch.object(self, "get", side_effect=fail_second_page), self.assertRaises(OSError):
            self.workflow("0.1.2", True)
        self.assertEqual(self.uploads, [])

    def test_reject_unsafe_or_duplicate_dispatch(self):
        for version in ("", mp.REFRESH, "0.0.1", "0.0.2", "0.0.3", "9.9.9", "0.1.2; echo invalid", "../0.1.2", "0.01.2"):
            with self.subTest(version=version), self.assertRaises(mp.WorkflowError):
                self.workflow(version, True)
        for extra in (dict(GITHUB_REF="refs/heads/topic"), dict(GITHUB_EVENT_NAME="push"),
                      dict(GITHUB_RUN_ATTEMPT="2"), dict(JETBRAINS_MARKETPLACE_TOKEN="")):
            with self.assertRaises(mp.WorkflowError):
                self.workflow("0.1.2", True, **extra)
        self.submitted = {"error": "unauthorized"}
        with self.assertRaises(mp.WorkflowError):
            self.workflow("0.1.2", True)
        self.assertEqual(self.uploads, [])

    def test_wrong_archive(self):
        self.assets[4] = b"X" * len(self.assets[4])
        with self.assertRaisesRegex(mp.WorkflowError, "SHA-256"):
            self.workflow("0.1.2", True)
        for data in (b"not a zip", plugin_zip("0.1.2", "other.plugin"), plugin_zip("0.1.2", xml_version="0.1.3")):
            self.assets[4] = data
            self.releases[3]["assets"][0].update(size=len(data), digest="sha256:" + hashlib.sha256(data).hexdigest())
            with self.assertRaises(mp.WorkflowError):
                self.workflow("0.1.2", True)
        self.assertEqual(self.uploads, [])

    def test_uncertain_upload_is_not_retried(self):
        self.upload_response = b'{"id":123,"version":"0.1.1"}'
        with self.assertRaisesRegex(mp.WorkflowError, "Check Marketplace"):
            self.workflow("0.1.2", True)
        self.assertEqual(len(self.uploads), 1)
        self.assertFalse(self.summary.exists())
        self.assertFalse(self.output.exists())


class DropdownTest(unittest.TestCase):
    def setUp(self):
        workflow = (SCRIPTS.parents[1] / options.WORKFLOW).read_text()
        self.empty = options.render(workflow, "sync", [])

    def test_release_submit_refresh(self):
        first = options.render(self.empty, "add", ["0.0.2"])
        both = options.render(first, "add", ["0.0.10"])
        self.assertIn("          - '0.0.10'\n          - '0.0.2'\n", both)
        self.assertEqual(options.render(both, "add", ["0.0.2"]), both)
        self.assertEqual(options.render(both, "sync", ["0.0.2", "0.0.1"]), first)
        self.assertEqual(options.render(first, "sync", []), self.empty)
        self.assertIn("          - 'Refresh list'", self.empty)

    def test_reject_bad_inputs_and_markers(self):
        for source in (self.empty.replace(options.BEGIN, ""), self.empty + options.END,
                       self.empty.replace(options.END, "  jobs:\n" + options.END)):
            with self.assertRaises(mp.WorkflowError):
                options.render(source, "sync", [])
        with self.assertRaises(mp.WorkflowError):
            options.render(self.empty, "add", ["0.1.0'\njobs:"])

    def test_update_is_scoped_to_the_checked_out_workflow(self):
        env = dict(GITHUB_REF="refs/heads/main", GITHUB_EVENT_NAME="workflow_dispatch",
                   GH_MARKETPLACE_WORKFLOW_PAT="dummy-pat", GITHUB_REPOSITORY="example/plugin", VERSION="0.1.0")
        with patch.dict(os.environ, env, clear=True), patch.object(options, "summary"), \
                patch.object(subprocess, "check_output", side_effect=["blob-id", self.empty.encode()]), \
                patch.object(options, "urlopen") as put:
            put.return_value.__enter__.return_value.status = 200
            options.update("add")
            put.assert_called_once()
            request = put.call_args.args[0]
            self.assertEqual(request.get_method(), "PUT")
            self.assertEqual(request.full_url, "https://api.github.com/repos/example/plugin/contents/" + options.WORKFLOW)
            self.assertEqual(request.get_header("Authorization"), "Bearer dummy-pat")
            body = json.loads(request.data)
            self.assertEqual(body["branch"], "main")
            self.assertEqual(body["sha"], "blob-id")
            self.assertEqual(base64.b64decode(body["content"]).decode(), options.render(self.empty, "add", ["0.1.0"]))

    def test_no_write_on_no_change_or_missing_secret(self):
        env = dict(GITHUB_REF="refs/heads/main", GITHUB_EVENT_NAME="workflow_dispatch", VERSIONS="[]")
        with patch.dict(os.environ, env, clear=True), patch.object(options, "summary"), \
                patch.object(subprocess, "check_output", side_effect=["sha", self.empty.encode()] * 2), \
                patch.object(options, "urlopen") as put:
            options.update("sync")
            os.environ["VERSIONS"] = '["0.1.0"]'
            with self.assertRaisesRegex(mp.WorkflowError, "GH_MARKETPLACE_WORKFLOW_PAT"):
                options.update("sync")
            put.assert_not_called()
