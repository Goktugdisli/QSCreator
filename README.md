<h1><img src="assets/icon.svg" width="36" align="absmiddle" alt="QS Creator" /> QS Creator (QuickSettings Tile Creator)</h1>

A lightweight Android app for creating and customizing **Quick Settings tiles** backed by root (`su`) or unprivileged shell (`sh`) scripts.
Made for personal usage in search of something more efficient using an llm.

## Features

- **12 Reusable Tile Slots (`TileSlot01Service` – `TileSlot12Service`):** Only enabled slots appear in the Android Quick Settings edit drawer.
- **3 Tile Modes:**
  - **Toggle (`ON` / `OFF`):** Separate `ON`, `OFF`, and optional `State Check` scripts.
  - **One-Shot (`Action`):** Executes a single script on tap.
  - **Cycle (`2–5 Steps`):** Cycles through multiple scripted states.

## Requirements

- **Android 10+**
- **Root (`su`)** via Magisk, KernelSU, KernelSU Next, or APatch *(only needed for root-enabled tiles; non-root `sh` tiles work without root)*

## Quick Start

1. Install `QSCreator.apk` from Releases.
2. Open **QS Creator** and tap **Check Root** to grant `su` permission once.
3. Tap **+ New QS Tile** (or **⋮ → Load Preset**), configure your scripts, then tap **Pin QS** (Android 13+) or add the tile from the Quick Settings edit drawer.
4. Long-press any tile in Quick Settings anytime to edit its name, icon, or scripts.

## Building from Source

Requires Android SDK 35 and Gradle 8.13:

```bash
./build_qscreator.sh
```

The release APK is written to `out/QSCreator.apk`.
