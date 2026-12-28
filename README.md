<p align="center">
  <img src="src/main/resources/META-INF/pluginIcon.svg" alt="" width="96" height="96">
</p>

<h1 align="center">Changelist Behavior</h1>

<p align="center">
  Stage Git changes, navigate between diffs and follow the active file in the Commit tree of JetBrains IDEs.
</p>

<p align="center">
  <a href="https://plugins.jetbrains.com/plugin/37705-changelist-behavior"><img src="https://img.shields.io/jetbrains/plugin/v/37705?label=JetBrains%20Marketplace&amp;logo=jetbrains&amp;logoColor=white" alt="Changelist Behavior version on JetBrains Marketplace"></a>
  <a href="https://plugins.jetbrains.com/plugin/37705-changelist-behavior"><img src="https://img.shields.io/jetbrains/plugin/d/37705" alt="JetBrains Marketplace downloads"></a>
  <a href="#compatibility"><img src="https://img.shields.io/badge/IntelliJ%20Platform-261.22158%2B-6454C0.svg" alt="IntelliJ Platform build 261.22158 and later"></a>
  <a href="https://github.com/the-shop/mitnc/blob/main/LICENSE"><img src="https://img.shields.io/badge/License-MITNC--1.0-red.svg" alt="License: MITNC-1.0"></a>
</p>

<p align="center">
  <a href="#installation">Installation</a> ·
  <a href="#git-staging">Git staging</a> ·
  <a href="#options">Navigation options</a> ·
  <a href="#compatibility">Compatibility</a> ·
  <a href="#build-from-source">Build from source</a> ·
  <a href="#license">License</a>
</p>

## Installation

1. In your IDE, open **Settings → Plugins → Marketplace**.
2. Search for [Changelist Behavior](https://plugins.jetbrains.com/plugin/37705-changelist-behavior) and click **Install**.
3. In a Git project, choose **Commit → ⋮ → Configure Local Changes → Changelists**.

Git staging works immediately with the bundled **Git** plugin enabled. The two [navigation options](#options) are off by default. Switching to **Staging Area** hides the plugin’s staging controls and pauses its navigation features without changing your preferences.

<details>
<summary>Install from a ZIP file</summary>

Download `changelist-behavior-<version>.zip` from [GitHub Releases](https://github.com/shuryak/changelist-behavior-plugin/releases) or [build it locally](#build-from-source). In **Settings → Plugins**, open the gear menu, choose **Install Plugin from Disk…** and select the ZIP without unpacking it.

</details>

## Git staging

Hover over a file or folder in **Commit**. Click **+** at the right edge of the row to stage it or **−** to unstage it. A row with both staged and unstaged changes shows both buttons.

<img src="docs/screenshots/git-staging.png" width="344" alt="GoLand Commit toolbar with plus and minus buttons. The selected checkout.go row shows plus and the hovered shipping.go row shows minus.">

Here, `checkout.go` stays selected while the pointer is over `shipping.go`. Clicking **−** beside `shipping.go` unstages only that file. Clicking **+** on the toolbar stages `checkout.go`. The checkboxes control what the IDE commits.

To act on several files or folders, highlight rows from the same Git repository and use the toolbar or right-click the selection. The context menu offers **Stage File** and **Unstage File** for a file, or **Stage Folder** and **Unstage Folder** for a folder. Under **Unversioned Files**, only staging is available.

- **Stage** saves the affected files and adds their current contents to the Git index.
- **Unstage** resets their index entries to `HEAD` and keeps local edits intact. Newly added files return to **Unversioned Files**.

Use `git diff --cached` to review the Git index before committing from a terminal.

### Folders and multiple changelists

Folder actions include nested files, even when the folder is collapsed. If `src` appears more than once in the tree, each row has its own scope.

- Click **+** on **Unversioned Files → src** to stage only the new files under `src`.
- Click **+** on **Feature → src** to stage files listed in that changelist. Files listed only under **Bugfix → src** keep their current staging state.

> [!IMPORTANT]
> Both actions operate on **whole files**. If `shipping.go` has edits in both **Feature** and **Bugfix**, staging it from either list adds both sets of edits and replaces any partial staging. Unstaging removes all its changes from the index.

## Options

Open **Commit → ⋮ → Changelist Behavior** to enable either navigation option or both. The IDE saves each setting per project.

![GoLand Commit menu with Changelist Behavior below Configure Local Changes and both options enabled](docs/screenshots/changelist-behavior-menu.png)

### Always Select Opened File

When the Commit tree is visible, it selects the file in the active editor or the working copy of the active diff. Focus stays in the editor. If the file is missing from the tree, the selection stays unchanged.

### Go to Declaration in Diff for Changed Files

Use the IDE’s **Go to Declaration** action with your existing keymap. If the destination file has local changes, its diff opens in an editor tab at the declaration on the **Current version** side. The declaration itself can be unchanged.

If the file has no local changes, the reference is ambiguous, or a diff is unavailable, the IDE handles navigation as usual.

For example, use **Go to Declaration** on `shippingFee(total)` in the `checkout.go` diff. With both options enabled, the plugin selects `shipping.go` in **Commit** and opens its diff at `shippingFee`. The new free-shipping rule is right below the declaration.

![GoLand with shipping.go selected in Commit and its side-by-side diff open at shippingFee. The original checkout.go diff is still open in the adjacent tab.](docs/screenshots/declaration-in-diff.png)

Use **Back** to return to the call in the original diff. The selection in **Commit** follows you back to `checkout.go`.

---

**Show Usages** works with either option. Browsing results and previews keeps the popup open. Press **Enter** or double-click a result to navigate. The popup closes when the active editor changes or the caret moves in it.

## Compatibility

The plugin requires IntelliJ Platform **2026.1 or later** (build `261.22158` or newer) with the platform, language and VCS modules. Only the staging actions require the Git plugin. Navigation works independently of Git and has no language-specific dependencies.

The plugin declares no upper build limit. This allows installation on newer IDE builds, but future API changes can still affect compatibility.

| IDE | Verified locally |
| --- | --- |
| IntelliJ IDEA 2026.1 OSS (Linux, `261.22158.277`) | Unit tests, Plugin Verifier and the full UI suite |
| GoLand 2026.1.1 | Unit tests, Plugin Verifier and Git staging UI scenarios |
| IntelliJ IDEA 2026.2.3 | Unit tests, Plugin Verifier and the full UI suite |
| DataGrip 2026.3.1 | Unit tests and Plugin Verifier |
| IntelliJ IDEA 2026.3.2 (Linux) | Unit tests, Plugin Verifier and the full UI suite with the plugin built on 261 |

CI runs Plugin Verifier against the target IntelliJ IDEA and GoLand versions from `gradle.properties`, IntelliJ IDEA 2026.2.3 and the latest stable IntelliJ IDEA on branch 263 or later.

## Build from source

Use **JDK 21** and the included Gradle wrapper. On Windows, use `gradlew.bat`.

```sh
./gradlew test buildPlugin verifyPluginStructure
```

The installable ZIP is in `build/distributions/`. Gradle downloads IntelliJ IDEA by default. To use an installed IDE, pass `-PplatformLocalPath=/path/to/ide` or set `platformLocalPath` in your user-level Gradle properties.

<details>
<summary>Development and testing</summary>

| Command | What it does |
| --- | --- |
| `./gradlew runIde` | Starts a sandbox IDE with the plugin installed. |
| `./gradlew test` | Checks action registration, navigation, preview history and popup behavior. |
| `./gradlew ideTest` | Exercises Git staging, the Commit menu, editor selection, diff navigation, Back and Show Usages in a sandbox IDE. |
| `./gradlew verifyPlugin` | Checks binary compatibility and rejects experimental, internal and override-only API violations. |

The full UI suite needs IntelliJ IDEA with Java and Git support, Git, Python 3.9+ and a graphical desktop. If your Gradle properties point to GoLand, override them for this run with `./gradlew ideTest -PplatformLocalPath=/path/to/idea`. Keep the test window in focus until it exits. CI uses a separate Xvfb display.

The tests create a disposable Git repository under `build/ideTest/fixture/`. They exercise the row buttons, toolbar and context menu, then check the index with `git diff --cached`. Cases include partially staged files, collapsed folders, nested untracked files and the same folder in two changelists.

With `platformLocalPath`, Plugin Verifier checks the specified installation. To supply a local verifier CLI, pass `-PverifierCli=/path/to/verifier.jar`.

</details>

<details>
<summary>Publishing a GitHub release</summary>

Open **Actions → Release → Run workflow**, select `main` and enter a version such as `0.0.1`. Use three numeric components and a version at least as high as the one in `gradle.properties`. GitHub Actions needs permission to push to `main` and create release tags.

Regular builds use the version in `gradle.properties`. The release workflow sets it to the requested version and creates a local commit and annotated tag, for example `release-0.0.1`. After all checks pass, it pushes both together and publishes the GitHub release with the ZIP attached.

Release notes list commit subjects since the previous `release-X.Y.Z` tag on `main`, oldest first. The first release includes the full history. The workflow skips subjects that exactly match `release-X.Y.Z`.

Existing tags are never overwritten. If publication fails after the push, finish the release from the existing tag using the ZIP built from that commit.

</details>

## JetBrains Marketplace updates

**Release** publishes the ZIP on GitHub and adds the version to the **Marketplace** dropdown. Submission to JetBrains is a separate manual action. After approval, the update becomes available on **Stable**.

Open [Actions → Marketplace](https://github.com/shuryak/changelist-behavior-plugin/actions/workflows/marketplace.yml), click **Run workflow**, select `main` and choose a version. **Submit** is off by default.

| Version | Submit | Result |
| --- | --- | --- |
| Refresh list | Off | Rebuild the dropdown without uploading. Reopen **Run workflow** after the run finishes. |
| `X.Y.Z` | Off | Check the release ZIP, SHA-256 digest, plugin ID and version without uploading. |
| `X.Y.Z` | On | Repeat the checks and submit that exact ZIP for review. |

**Refresh list** stays available even when there are no new versions. The workflow checks published GitHub releases with a `release-X.Y.Z` tag reachable from `main` and a matching `changelist-behavior-X.Y.Z.zip`. It skips drafts, prereleases, the manually submitted `0.0.1`, versions returned by Marketplace and submissions recorded in successful Marketplace runs. GitHub run history helps cover pending reviews but is subject to retention. The workflow repeats these checks before submitting.

The dropdown lives in [marketplace.yml](.github/workflows/marketplace.yml). After a release or a confirmed submission, Actions commits the updated choices to `main` only if they changed. These maintenance commits are excluded from release notes. If the list is stale, run **Refresh list** with **Submit** off.

### Repository secrets

Under **Settings → Secrets and variables → Actions**, add two repository secrets.

| Secret | Purpose |
| --- | --- |
| `JETBRAINS_MARKETPLACE_TOKEN` | Read Marketplace versions and upload the selected update. |
| `GH_MARKETPLACE_WORKFLOW_PAT` | Update the version dropdown. Use a [fine-grained GitHub token](https://github.com/settings/personal-access-tokens/new) scoped to this repository with **Contents** and **Workflows** set to **Read and write**. The owner must be allowed to commit directly to `main`. |

If an upload fails or the response is unclear, check the update in Marketplace before starting a new manual run. Rerunning an upload is disabled to avoid sending it twice.

Run the offline workflow tests with `python3 -B -m unittest discover -s .github/tests -v`. They use fake GitHub and Marketplace responses.

## AI disclosure

This project’s code, tests and documentation are written using generative AI. The plugin itself runs locally using IntelliJ Platform APIs and requires no AI service or API key.

## License

Copyright © 2026 shuryak. This project is distributed under the [MITNC-1.0 license](LICENSE), a [source-available license](https://github.com/the-shop/mitnc) with MIT-style permissions and the exclusions in Section 2.

`SPDX-License-Identifier: LicenseRef-MITNC-1.0`
