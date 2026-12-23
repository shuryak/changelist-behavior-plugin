<p align="center">
  <img src="src/main/resources/META-INF/pluginIcon.svg" alt="" width="96" height="96">
</p>

<h1 align="center">Changelist Behavior</h1>

<p align="center">
  Jump between local diffs and keep the Commit tree in sync with your editor in JetBrains IDEs.
</p>

<p align="center">
  <a href="#compatibility"><img src="https://img.shields.io/badge/IntelliJ%20Platform-261%E2%80%93262-6454C0.svg" alt="IntelliJ Platform builds 261–262"></a>
  <a href="https://github.com/the-shop/mitnc/blob/main/LICENSE"><img src="https://img.shields.io/badge/License-MITNC--1.0-red.svg" alt="License: MITNC-1.0"></a>
</p>

<p align="center">
  <a href="#installation">Installation</a> ·
  <a href="#options">Options</a> ·
  <a href="#build-from-source">Build from source</a> ·
  <a href="#license">License</a>
</p>

In the `checkout.go` diff, use **Go to Declaration** on `shippingFee(total)`. With both options enabled, the plugin selects `shipping.go` in **Commit** and opens its diff at `shippingFee`. The new free-shipping rule is right below the declaration.

![GoLand with shipping.go selected in Commit and its side-by-side diff open at shippingFee. The original checkout.go diff is still open in the adjacent tab.](docs/screenshots/declaration-in-diff.png)

Use **Back** to return to the call in the original diff. The selection in **Commit** follows you back to `checkout.go`.

## Installation

1. Download `changelist-behavior-<version>.zip` from **Releases** or [build it locally](#build-from-source). Leave the ZIP intact.
2. In **Settings → Plugins**, open the gear menu, choose **Install Plugin from Disk…** and select the ZIP.
3. Open **Commit → ⋮ → Changelist Behavior** and enable either option or both.

![GoLand Commit menu with Changelist Behavior below Configure Local Changes and both options enabled](docs/screenshots/changelist-behavior-menu.png)

> [!TIP]
> If the menu is disabled, choose **Commit → ⋮ → Configure Local Changes → Changelists**. Switching to **Staging Area** pauses both features and keeps your settings.

## Options

Both options start **off** and are saved independently for each project.

### Always Select Opened File

When the Commit tree is visible, it selects the file in the active editor or the working copy of the active diff. Focus stays in the editor. If the file is missing from the tree, the selection stays unchanged.

### Go to Declaration in Diff for Changed Files

Use the IDE’s **Go to Declaration** action with your existing keymap. If the destination file has local changes, its diff opens in an editor tab at the declaration on the **Current version** side. The declaration itself can be unchanged.

If the file has no local changes, the reference is ambiguous, or a diff is unavailable, the IDE handles navigation as usual.

---

**Show Usages** works with either option. Browsing results and previews keeps the popup open. Press **Enter** or double-click a result to navigate. The popup closes when the active editor changes or the caret moves in it.

## Compatibility

The plugin targets IntelliJ Platform builds **`261.23567` through `262.*`** with the platform, language and VCS modules. It has no dependency on a particular programming language.

| IDE | Verified locally |
| --- | --- |
| GoLand 2026.1.1 | Unit tests and Plugin Verifier |
| IntelliJ IDEA 2026.2.3 | Unit tests, Plugin Verifier and UI tests |

Other JetBrains IDEs in this range may work. Build 263 is excluded because Plugin Verifier could not resolve the VCS dependencies.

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
| `./gradlew ideTest` | Opens a temporary Git project in IntelliJ IDEA and exercises the Commit menu, editor selection, diff navigation, Back and Show Usages. |
| `./gradlew verifyPlugin` | Checks binary compatibility and rejects experimental, internal and override-only API violations. |

The UI suite uses the default IntelliJ IDEA SDK, Git, Python 3.9+ and a graphical desktop. Keep the test window in focus until it exits. The generated Java project and test plugin stay under `build/ideTest/`. CI runs the suite on a separate Xvfb display.

With `platformLocalPath`, Plugin Verifier checks the specified installation. To supply a local verifier CLI, pass `-PverifierCli=/path/to/verifier.jar`.

</details>

<details>
<summary>Publishing a release</summary>

Open **Actions → Release → Run workflow**, select `main` and enter a version such as `0.0.1`. GitHub Actions needs permission to push to `main` and create release tags.

The workflow sets the version in `gradle.properties`. After all checks pass, it pushes a commit and annotated tag named `release-0.0.1`, then publishes the GitHub release with the ZIP attached.

Release notes list commit subjects since the previous `release-X.Y.Z` tag on `main`, oldest first. The first release includes the full history. The workflow skips subjects that exactly match `release-X.Y.Z`.

Existing tags are never overwritten. If publication fails after the push, finish the release from the existing tag using the ZIP built from that commit.

</details>

## AI disclosure

This project’s code, tests and documentation are written using generative AI. The plugin itself runs locally using IntelliJ Platform APIs and requires no AI service or API key.

## License

Copyright © 2026 shuryak. This project is distributed under the [MITNC-1.0 license](LICENSE), a [source-available license](https://github.com/the-shop/mitnc) with MIT-style permissions and the exclusions in Section 2.

`SPDX-License-Identifier: LicenseRef-MITNC-1.0`
