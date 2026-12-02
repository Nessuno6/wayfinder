<p align="center">
  <img src="docs/images/icon.svg" width="112" alt="Wayfinder icon" />
</p>

<h1 align="center">Wayfinder — One UI 9 Desktop Edition</h1>

<p align="center">
  <b>A desktop-grade, One UI 9–styled, tabbed Android file manager for Galaxy Tabs, Android Desktop Mode (Android 15 / 16 / 17), and Googlebooks.</b><br>
  Title-bar tabs, freeform floating windows, Miller Columns with Grid/List right pane, SFTP/SSH + embedded terminal drawer, Shizuku &amp; Root support, <code>.7z</code>/<code>.rar</code>/AES-256 <code>.zip</code> archives, built-in code editor, storage analyzer, and customizable keyboard shortcuts.
</p>

<p align="center">
  <a href="https://github.com/Nessuno6/wayfinder/releases/latest"><b>⬇ Download Signed Release APK</b></a>
  &nbsp;·&nbsp; <a href="#features">Features</a>
  &nbsp;·&nbsp; <a href="#keyboard-shortcuts">Shortcuts</a>
  &nbsp;·&nbsp; <a href="#google-drive-full-access">Google Drive Setup</a>
  &nbsp;·&nbsp; <a href="#building-from-source">Build</a>
  &nbsp;·&nbsp; <a href="#contributors">Contributors</a>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Android-15%20%7C%2016%20%7C%2017-145EC9" alt="Android 15/16/17" />
  <img src="https://img.shields.io/badge/Design-One%20UI%209-3E91FF" alt="One UI 9 Design System" />
  <img src="https://img.shields.io/badge/Architecture-Universal%20Pure%20JVM-25B871" alt="Universal Pure JVM APK" />
  <img src="https://img.shields.io/badge/License-Apache%202.0-555555" alt="Apache 2.0" />
</p>

---

## What Is This Fork?

This is a feature-expanded, **One UI 9**–styled fork of [parijat-star/wayfinder](https://github.com/parijat-star/wayfinder), tailored for **Samsung Galaxy Tabs**, **Android Desktop Windowing**, and **Googlebook OS**. It remains a **pure Kotlin/JVM universal APK** (~9 MB minified release build) that runs natively on both `arm64-v8a` and `x86_64`.

---

## Features

### One UI 9 Design System
- **Neutral Gray Scale & True-Black Dark Mode:** `#F3F3F5` background / `#FCFCFF` flat cards in light mode; `#010102` true black / `#17171A` cards in dark mode.
- **Signature Subtle Blue Accents:** Soft One UI blue highlights (`#E7F0FF` / `#145EC9` light; `#182A44` / `#82B8FF` dark) across selected sidebar rows, active toolbar toggles, Miller Columns, and tabs.
- **26dp Flat Cards, 28dp Panels & 999dp Capsules:** Consistent One UI 9 geometry, press recoil feedback (`100ms` down → `350ms` decelerate release), and a **frosted-glass floating action pill** (powered by Haze 24dp backdrop blur) for instant access to Terminal, Storage Analyzer, Connect Server, and Shizuku/Root.
- **Clean Status Bar Handling:** Keeps the system status bar visible in fullscreen tablet mode and only draws into the desktop caption bar when running in desktop/freeform windowing.

### Desktop-Class File Management & Freeform Windowing
- **Title-Bar Tabs & Floating Windows:** Open (`Ctrl+T`), close (`Ctrl+W`), reopen (`Ctrl+Shift+T`), duplicate, reorder, tear off into new windows, or right-click any tab → **Make it a floating window** (`WINDOWING_MODE_FREEFORM`).
- **Five View Modes + Miller Columns Right-Pane Grid:**
  - **Details (`Ctrl+1`), List, Grid (`Ctrl+2`), Dual-Pane Commander (`F3` / `F5` copy / `F6` move)**
  - **Miller Columns (`Ctrl+3`):** Right-click or long-press the **Columns** toolbar icon to switch the right-most column between **List view** and **Grid view (Thumbnails)**.
- **Quick Look Overview & Freeform Preview Windows:**
  - Tapping any image opens the **Quick Look** overview popup with `←` / `→` previous/next navigation.
  - Tap the **Pop-out** button in Quick Look (or right-click any file → **Preview in freeform window**, or `Alt+Space`) to open PDFs, images, code, or archives in independent, resizable multi-instance freeform windows.
- **Visible Empty Trash Banner:** One-tap **Empty Trash** capsule button right at the top of the Trash view.

### Power Tools Built In
- **SFTP / SSH + Embedded Terminal Drawer (`Ctrl+\``):**
  - Mount **SFTP (`sftp://`, port 22)** alongside **SMB 2/3**, **WebDAV/S**, **FTP/S**, **OneDrive**, **Dropbox**, and **Google Drive**.
  - Toggle the bottom **Terminal Drawer** (`Ctrl+\``) to run local `/system/bin/sh`, **remote SSH commands** when browsing an `sftp://` mount, or **Shizuku/Root (`#`)** shell commands tracking your active folder.
- **Shizuku & Root Privileged Provider:**
  - Transparently escalates to **Shizuku** or **Root (`su`)** when standard access is restricted (e.g., `/Android/data`, `/Android/obb`, system paths) and provides a privileged `DocumentsProvider` fallback for Cross-Device Phone (`QuickAccessDocumentsProvider`).
- **Expanded Archive Support:**
  - Browse, preview, and extract **`.7z`** (`commons-compress` + `xz`), **`.rar`** (`junrar`), **`.tar.gz` / `.tgz` / `.tar`**, and **`.zip`** (with native **WinZip AES-256** encrypted ZIP creation & extraction).
- **Built-in Text & Code Editor (`Ctrl+E`):**
  - Line-number gutter, Find in file (`Ctrl+F`), word-wrap toggle, dirty indicator, and Save (`Ctrl+S`) across local, SFTP, SMB, WebDAV, FTP, and Shizuku/Root files.
- **Storage Analyzer (`Ctrl+Shift+U`):**
  - Visual category breakdown bar (Videos, Images, Audio, Documents, Archives, Code, APKs, Other), proportional Top Folders (click to jump), and Largest Files (click to reveal).
- **Customizable Keyboard Shortcuts & Power Tools Settings (`Ctrl+,`):**
  - One UI 9 **Keyboard shortcuts** page modeled after Samsung's App shortcuts UI: tap any action to capture a custom key combination on your physical keyboard, clear (`Not set`), or **Reset all**.
  - **Power tools** page to toggle the floating glass pill, freeform Quick Look default, image Quick Look default, Miller Columns grid right pane, Shizuku/Root escalation, Terminal privileged mode, and cache clearing.
- **Linux Terminal Integration:**
  - Auto-discovers Googlebook `GuestDocumentsProvider`, Crostini, and Samsung One UI's Android Virtualization Framework Linux Terminal (`com.android.virtualization.terminal` → `/mnt/shared` `Download` folder).

---

## Keyboard Shortcuts

All shortcuts below can be customized or disabled in **Settings (`Ctrl+,`) → Keyboard shortcuts**:

| Shortcut | Action |
| :--- | :--- |
| `Ctrl + \`` | Toggle Embedded Terminal Drawer |
| `Ctrl + E` | Edit selected file in Built-in Text Editor |
| `Ctrl + Shift + U` | Open Storage Analyzer |
| `Space` | Quick Look Preview (with `←` / `→` prev/next) |
| `Alt + Space` | Preview selected file in Freeform Window |
| `Ctrl + K` | Command Palette |
| `Ctrl + Shift + K` | Connect to Server (SMB, SFTP, WebDAV, FTP) |
| `Ctrl + ,` | Open Settings (Integrations, Appearance, Files, Shortcuts, Power tools) |
| `Ctrl + T` / `Ctrl + W` | New Tab / Close Tab |
| `Ctrl + 1` / `2` / `3` / `F3` | Details / Grid / Miller Columns / Dual-Pane Commander |
| `Ctrl + F` / `Ctrl + L` | Search Folder / Focus Address Bar |
| `Ctrl + Shift + R` | Batch Rename |

---

## Google Drive Full Access

Wayfinder includes full **Google Drive REST API v3** support (`DriveRestFileSystem`) via Android's `AccountManager`. To browse your entire **My Drive** (instead of picking individual folders via SAF):

1. Open [Google Cloud Console](https://console.cloud.google.com/) (or your Firebase project → Project Settings → Cloud Console).
2. Enable **Google Drive API** under **APIs & Services → Library**.
3. Configure **OAuth consent screen** (External, Testing mode) and add your Gmail address under **Test users**.
4. Create an **OAuth 2.0 Client ID → Android** with:
   - **Package name:** `com.droid.wayfinder`
   - **SHA-1 fingerprint:** your signing keystore's SHA-1 (`keytool -list -v -keystore <keystore>`)

---

## Building from Source

Requires **JDK 17+** and **Android SDK 36** (`ANDROID_HOME` configured):

```bash
# Debug APK
./gradlew assembleDebug

# Unit tests
./gradlew testDebugUnitTest

# Signed Release APK (R8 minified, ~9 MB)
WAYFINDER_KEYSTORE_PATH=/path/to/release.jks \
WAYFINDER_KEYSTORE_PASSWORD=... \
WAYFINDER_KEY_ALIAS=... \
WAYFINDER_KEY_PASSWORD=... \
./gradlew assembleRelease
```

---

## Contributors

- **IlDea** ([@Nessuno6](https://github.com/Nessuno6)) — Maintainer, One UI 9 Desktop Edition
- **Gemini Code Assist** (`gemini-code-assist[bot]`) / **Antigravity** — AI co-authoring
- **Upstream Wayfinder:** [parijat-star/wayfinder](https://github.com/parijat-star/wayfinder) and its contributors (Apache License 2.0)
- **Icons & Design Reference:** Bundled MIT-licensed One UI vector icons ([oneui-icons](https://github.com/thatjoshguy67/oneui-icons))

## License

Licensed under the [Apache License 2.0](LICENSE). See [NOTICE](NOTICE) and [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) for third-party attributions.
