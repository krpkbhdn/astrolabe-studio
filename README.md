<div align="center">

<img src="packaging/icon.png" alt="Astrolabe Studio" width="96" />

# Astrolabe Studio

**One desktop app to run, watch and steer many local Claude Code sessions.**

Visual review of what Claude builds (screenshots and live websites), agent teams, notifications, and one-click approval of everything Claude asks for.

[![Release](https://img.shields.io/github/v/release/krpkbhdn/astrolabe-studio?label=release)](https://github.com/krpkbhdn/astrolabe-studio/releases)
![Platforms](https://img.shields.io/badge/Platforms-Windows%20%7C%20Linux%20%7C%20macOS-informational)
![Java](https://img.shields.io/badge/Java-25%20(JBR)-orange)
![Kotlin](https://img.shields.io/badge/Kotlin-2.4-7F52FF)
![License](https://img.shields.io/badge/License-Apache%202.0-blue)
[![Support](https://img.shields.io/badge/Support-Monobank%20jar-7B3FA0)](https://send.monobank.ua/jar/818BJnPM2e)

**English** · [Українська](README.uk.md)

</div>

![Overview](docs/images/overview.png)

**Contents:** [Why](#why) · [Web review](#web-review) · [Visual review](#visual-review) · [Quick start](#quick-start) · [Features](#features) · [Screenshots](#screenshots) · [Requirements](#requirements) · [Install](#install) · [Build from source](#build-and-run-from-source) · [Build installers](#build-installers) · [Shortcuts](#keyboard-shortcuts) · [Configuration](#configuration) · [Support](#support-the-project) · [License](#license)

## Why

Working with several Claude Code sessions means a pile of terminals, and you never know which one is waiting for you.
Astrolabe Studio puts them in one window: every session shows its status, and every question, plan or permission request
becomes a dialog you can answer without hunting for the right terminal.

The feature no other Claude Code tool has is **Visual review**: when Claude changes a UI, you mark up its screenshots and send the marks straight back.

Everything runs **locally on your own Claude Code installation**. There is no server component and nothing proxies your sessions.

## Web review

Claude builds a website; you review the running page itself, not just screenshots. The **Web** tab (`Alt+F11`) embeds Chromium (JCEF), so you click the real page and tell Claude exactly what to change.

![Web review: comments, drawings and sending marks to a Claude session](docs/images/web-review.gif)

- **Pick elements** (`I`) and leave a comment: a numbered pin is anchored to the element (selector, XPath, computed styles, source hint).
- **Draw on the page**: pen (`P`), rectangle (`B`), ellipse (`E`), arrow (`A`), ring an element (`C`) and a marquee selection of many elements (`M`). Marks are anchored to page elements, saved automatically, can carry a comment (`Q`) and are rendered onto the screenshots that go to Claude. The prompt tells Claude how to read crosses, circles and arrows.
- **Edit styles live** in the inspector and see the result at once; the changes go into the feedback.
- **Device mode**: mobile, tablet and desktop presets or a custom size, rotation and zoom up to 400%; feedback is scoped per device category.
- **Overlays**: spacing, audit, similar elements and contrast, plus a layer stack under the cursor (right-click).
- **Screenshots to Review**: the visible part, the whole page or a dragged region go to the Review tab (`S`, `Shift+S`, `R`).
- **Lock** (`L`) turns page interaction off so you can draw and pick without clicking through; `F5` / `Ctrl+F5` reload the page.
- **Send** puts the open items into the bound or a chosen session as a prompt (through its queue), or starts a new one; **Approve** settles the revision.

Plain-key hotkeys work on the web canvas only. The Web tab needs the JCEF flavour of JetBrains Runtime (`jbrsdk_jcef`); the build checks it, and without it the tab explains what is missing.

**Review or Web?** Use [Visual review](#visual-review) for images Claude produced (screenshots, mockups); use Web review for a page that is running right now.

## Visual review

Claude changes a UI, takes screenshots and hands them to you. You circle what is wrong, write a comment on each mark, and
the annotated images go back into the session. No more describing "the third button on the left" in words.

![Visual review: marks and comments on a screenshot](docs/images/review.png)

<details>
<summary>Light theme</summary>

![Visual review, light theme](docs/images/review-light.png)

</details>

**How it works**

1. Claude calls the MCP tool `submit_screenshots` with the images it made. The first call asks your permission, because the app copies the given files.
2. The **Review** tab (`Ctrl+Shift+Z`) shows them, with a badge counting reviews that wait for you. It never opens by itself.
3. You mark problems with **Rectangle**, **Ellipse**, **Pin** or **Freeform** (a polygon placed point by point, closed by a click on the first point). Marks can be moved, resized by 8 handles, and polygon vertices dragged. Marks are numbered on every image and each has its own comment.
4. **Send** hands the annotated images plus a `review.md` with all comments to the bound or a chosen session through its prompt queue, or starts a new session. **Approve** closes the review.

Reviews older than 7 days are deleted automatically (`astrolabe.review.retention`).

Bonus: the bundled plugin skill `visual-review` teaches Claude to take and submit screenshots on its own.

## Quick start

1. Install and log in to [Claude Code](https://code.claude.com/docs/en/overview).
2. Install Astrolabe Studio from [Releases](https://github.com/krpkbhdn/astrolabe-studio/releases) (`.msi`, `.deb`, `.rpm`, `.tar.gz`, `.dmg`; see [Install](#install)), or [build it from source](#build-and-run-from-source).
3. Start the app, press `Ctrl+Shift+O` to add a project folder, then `Ctrl+Shift+T` to start a Claude session in it.

When any session needs you, it turns red on the Overview and in the status bar; press `Ctrl+Shift+N` to answer the next one.

## Features

**Visual review**
- **[Web review](#web-review)**: an embedded Chromium tab for a running website: pick elements, pin comments, edit styles live, device presets, audit and spacing overlays, screenshots to Review, feedback sent to the session as a prompt.
- **[Visual review](#visual-review)**: Claude submits screenshots, you mark problem areas (rectangle, ellipse, pin, freeform polygon) with numbered comments in the Review tab, then send the annotated images and `review.md` back to a session or approve.

**Sessions**
- **Projects and sessions**: register project folders, start or resume Claude sessions in a real embedded terminal.
- **Live status**: every session is *idle*, *working* or *needs action*; the status bar, notifications and the "Sessions" screen show it at a glance.
- **Answer from the app**: questions, plan approvals, tool permissions and MCP forms open as modal dialogs. The terminal dialog stays live, and whichever answers first wins.
- **Plain shells**: PowerShell, cmd, Git Bash and WSL on Windows, your `$SHELL` elsewhere, as a tab next to Claude.

**Agents and automation**
- **Agent teams**: define roles (model, effort, tools) and start a lead that delegates to native subagents.
- **Assistant**: a Claude session outside any project that opens projects, starts sessions and drives the app through a dedicated MCP server.
- **Prompt library and queue**: reusable templates with placeholders, and a per-session queue that types the next prompt when a turn ends.
- **Run configurations**: start your app from the manager; Claude can register one for its own git worktree.

**Workspace**
- **Git tab**: changes with hunk-aware diff, commit, log graph, branches, stashes and tags.
- **Usage meters**: 5-hour and 7-day limits (Pro/Max plans only; Team plans get the per-session list instead) plus per-session model, context and cost.
- **Extensions**: manage plugins, marketplaces, MCP servers and skills.
- **Voice dictation** (experimental, Windows first): hold Space in the prompt, task and commit-message fields to dictate with a local Whisper model. Models are downloaded only when you ask.
- **Language servers (LSP)**: quick setup per project. The app detects the languages in your folder, installs the server (jdtls and kotlin-lsp are downloaded and checksum-verified automatically) and enables Claude's LSP plugin with one switch in Project settings → Languages. Supported: TypeScript/JavaScript (incl. React), CSS/SCSS/Less, C/C++, Java, Python, Rust, Go, C# and Kotlin.
- **Code Mode for MCP**: hide a project's chosen MCP servers from Claude and let it find tools by search and call them from a short JavaScript snippet instead, so large tool lists stop filling the context. Turn it on per project in Project settings → Code Mode, or ship it in a project preset. Isolation levels: a **GraalJS sandbox** inside the app (default, no extra software) or a **Docker/Podman container** (strongest boundary, choose it in Settings → Code Mode). Calls to read-only tools run on their own; everything else asks you first.
- **Trust levels**: *Ask*, *Trusted* or *Autonomous* per project (default in Settings → Trust); trusted projects auto-allow permission requests.
- **Project presets**: bundled layers (general, frontend, Angular) with plugins, skills, agents, MCP servers and instructions, applied to a project without touching its folder.
- **Session history search**: full-text search over past Claude transcripts with secrets masked; resume a hit in one click.
- **Command palette and shortcuts** for almost everything.

## Screenshots

![Answering a request from the app](docs/images/answer.png)
*Questions, plans and permissions open as dialogs, no need to find the terminal.*

| | |
|---|---|
| ![Sessions](docs/images/sessions.png)<br/>**Sessions** | ![Git changes](docs/images/git-changes.png)<br/>**Git: changes** |
| ![Git log](docs/images/git-log.png)<br/>**Git: log** | ![Teams](docs/images/teams.png)<br/>**Agent teams** |
| ![Usage](docs/images/usage.png)<br/>**Usage** | ![Notifications](docs/images/notifications.png)<br/>**Notifications** |
| ![Languages (LSP)](docs/images/lsp.png)<br/>**Languages (LSP)** | ![Code Mode](docs/images/code-mode.png)<br/>**Code Mode** |

<details>
<summary>Light theme</summary>

![Overview, light theme](docs/images/overview-light.png)

</details>

> The screenshots are rendered from the built-in preview with fake data.

## Requirements

To use the app:

- [Claude Code](https://code.claude.com/docs/en/overview) (the native `claude` binary), installed and logged in.
- `git` on `PATH` for the Git tab.

To build from source:

- A JDK to start Gradle (17 or newer). The build downloads **JetBrains Runtime 25** itself through the Foojay resolver
  (about 670 MB, once). Nothing else to install.
- Packaging must run on the target OS: an installer for Windows is built on Windows, `.deb` on Linux, `.dmg` on macOS.

> Windows is the most tested platform. Linux packages were installed on Ubuntu, Fedora and Manjaro; macOS has had less testing.

## Install

### Windows

Download the `.msi` from the [Releases](https://github.com/krpkbhdn/astrolabe-studio/releases) page, check it against the
published `.sha256` (`(Get-FileHash .\<installer>.msi).Hash`), and run it. It installs per user with a Start menu entry and a desktop shortcut.

> The installer is not code-signed, so Windows SmartScreen may warn. Choose *More info*, then *Run anyway*, after checking the hash.

### Verify a download

Each file has a `<file>.sha256` in `sha256sum` format (`sha256sum -c <file>.sha256`) and a build provenance attestation:

```sh
gh attestation verify <file> --repo krpkbhdn/astrolabe-studio
```

When the release carries `<file>.asc` signatures, import the public key `packaging/astrolabe-release.pub.asc` from this repository (`gpg --import packaging/astrolabe-release.pub.asc`) and check with `gpg --verify <file>.asc <file>`.

### Linux

Download the package for your distribution from [Releases](https://github.com/krpkbhdn/astrolabe-studio/releases) (x64):

```sh
sudo apt install ./astrolabe-studio-<version>-linux-x64.deb     # Debian, Ubuntu
sudo dnf install ./astrolabe-studio-<version>-linux-x64.rpm     # Fedora, RHEL, openSUSE (zypper install)
tar xzf astrolabe-studio-<version>-linux-x64.tar.gz && ./install.sh   # any distribution, e.g. Arch, Manjaro; per user, no root
```

The `.tar.gz` installer is described under [Build installers](#build-installers).

### macOS

Download the `.dmg` from [Releases](https://github.com/krpkbhdn/astrolabe-studio/releases), open it and drag the app to Applications. It is not signed or notarized, so on the first start use right-click, *Open*.

### Updates

On Windows, macOS and Linux the app checks the latest GitHub release and offers to install it. Every update must carry a valid GPG signature (`<file>.asc`) of the pinned release key and a matching SHA-256, otherwise it is not installed. The `.tar.gz` install updates itself per user; `.deb` and `.rpm` ask for your password through `pkexec` (polkit). Linux arm64 gets no update notice (only x64 is built).

## Build and run from source

```sh
git clone https://github.com/krpkbhdn/astrolabe-studio.git
cd astrolabe-studio
```

| Task | Windows (PowerShell) | Linux / macOS / Git Bash |
|---|---|---|
| Run the app | `.\gradlew run` | `./gradlew run` |
| Tests | `.\gradlew test` | `./gradlew test` |
| Compile, test, jar | `.\gradlew build` | `./gradlew build` |
| Installer | `.\gradlew packageMsi` (or `packageExe`) | `./gradlew packageDeb` (Linux), `./gradlew packageDmg` (macOS) |

Installers are written to `build/compose/binaries/main/<format>/`.

The first build needs internet: it downloads Gradle and JBR 25, so it takes a while. Without JBR the app falls back to the plain OS window frame; `-Dastrolabe.nativeFrame=true` forces the native OS frame even on JBR.

## Build installers

| Platform | Formats | Task |
|---|---|---|
| Windows x64 | `.msi`, `.exe` | `packageMsi`, `packageExe` |
| Linux x64 | `.deb` (Debian/Ubuntu), `.rpm` (Fedora/RHEL/openSUSE), AppImage folder (jpackage app image), portable `.tar.gz` (also for Arch/Manjaro) | `packageDeb`, `packageRpm`, `packageAppImage`, `packageTarGz` |
| macOS arm64 | `.dmg`, `.pkg` | `packageDmg`, `packagePkg` |

`./gradlew packageDistributionForCurrentOS` builds every format of the current OS. Results land in `build/compose/binaries/main/<format>/` (the `.tar.gz` in `tar/`). Local builds are not signed; releases built by CI carry GPG `.asc` signatures and a build provenance attestation (see [Verify a download](#verify-a-download)); the Windows and macOS installers themselves are not code-signed.

- Linux `.tar.gz`: `tar xzf astrolabe-studio-<version>-linux-x64.tar.gz`, `cd` into the folder and run `./install.sh` to add Astrolabe Studio to the application menu (`sudo ./install.sh` or `--system` for all users). It copies the app to `~/.local/opt/astrolabe-studio`, links `~/.local/bin/astrolabe-studio`, and adds the icon and `astrolabe-studio.desktop` under `~/.local/share` (system mode: `/opt`, `/usr/local/bin`, `/usr/share`); running it again updates. `./uninstall.sh` removes exactly that; your data in `~/.astrolabe-studio` stays.
- jpackage does not cross-compile: build on the target OS and architecture. Linux arm64 and Windows arm64 are untested.
- Needed: a JDK to start Gradle; the JBR 25 (JCEF) toolchain is downloaded by the build (about 670 MB, once). Windows `.msi`/`.exe`: WiX Toolset on `PATH` (3.x; not verified against newer versions). Linux: `rpmbuild` (for `.rpm`) and `fakeroot` (for `.deb`). macOS: Xcode command line tools.
- Linux: the `.deb` lists the libraries JCEF (Web tab) needs as `Recommends` and the `.rpm` and `.tar.gz` do not declare them, so a clean system may need `libnss3`, `libgbm`, `libatk` and similar.

## Keyboard shortcuts

<details>
<summary>Show all shortcuts</summary>

The table shows Windows and Linux chords. On macOS most of them use `Cmd` or `Cmd+Shift` instead (`Cmd+T`, `Cmd+O`, `Cmd+K`, `Cmd+1`..`9`, `Cmd+Shift+S/I/E/N/G/K/U/R/Y/Z/M`); `Alt+F12` is unchanged.

| Action | Shortcut |
|---|---|
| Command palette | `Ctrl+Shift+P` |
| Shortcut sheet | `F1` or `Ctrl+Shift+/` |
| Add project | `Ctrl+Shift+O` |
| New Claude session | `Ctrl+Shift+T` |
| Sessions | `Ctrl+Shift+S` |
| Answer next waiting session | `Ctrl+Shift+N` |
| Assistant / ask the assistant | `Ctrl+Shift+I` / `Ctrl+Shift+E` |
| Git tab / commit / push | `Ctrl+Shift+G` / `Ctrl+Shift+K` / `Ctrl+Shift+U` |
| Run selected configuration | `Ctrl+Shift+R` |
| Review | `Ctrl+Shift+Z` |
| Usage | `Ctrl+Shift+Y` |
| Notifications | `Ctrl+Shift+M` |
| Open terminal | `Alt+F12` |
| Project 1-9 / Overview | `Alt+1`..`Alt+9` / `Alt+0` |

Plain `Ctrl+letter` chords go to the terminal, which is why the app uses `Ctrl+Shift`.

</details>

## Configuration

Data lives in `~/.astrolabe-studio` (SQLite database `astrolabe-studio.db`); change the location with the `astrolabe.data-dir` property (or the `ASTROLABE_DATA_DIR` environment variable).
`./gradlew run` from a git worktree uses `<tmp>/astrolabe-studio-worktrees/<worktree folder>` instead, unless `ASTROLABE_DATA_DIR` is set.
Settings are `astrolabe.*` properties, see [`application.properties`](src/main/resources/application.properties).
The hooks and protocol reference is in [docs/claude-code-protocol.md](docs/claude-code-protocol.md).

## License

Licensed under the Apache License, Version 2.0 — see [LICENSE](LICENSE).

Copyright 2026 Bohdan Krupko

## Support the project

Astrolabe Studio is free and built in spare time. If it saves you time and you want to support the project and its author, you can buy me a coffee. Thank you!

Monobank jar (scan the QR code or click it):

<a href="https://send.monobank.ua/jar/818BJnPM2e"><img src="docs/images/monobank-qr.png" alt="Monobank QR code" width="320" /></a>
