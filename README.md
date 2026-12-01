# QS Creator

A lightweight (~145 KB) Android app for creating and managing custom **Quick Settings tiles** backed by root (`su`) or unprivileged shell (`sh`) scripts.

## Features

- **12 Reusable Tile Slots (`TileSlot01Service` – `TileSlot12Service`):** Only enabled slots appear in the Android Quick Settings edit drawer.
- **3 Tile Modes:**
  - **Toggle (`ON` / `OFF`):** Separate `ON`, `OFF`, and optional `State Check` scripts.
  - **One-Shot (`Action`):** Executes a single script on tap.
  - **Cycle (`2–5 Steps`):** Cycles through multiple scripted states (e.g., refresh rate presets).
- **Low-RAM & Fast Execution Architecture:**
  - **Zero external UI/AndroidX dependencies:** Pure Android platform `Activity`, `Toolbar`, `ScrollView`, `Theme.DeviceDefault`, and `android.util.AtomicFile`.
  - **Two-process split (`:ui` vs background QS):** UI allocations stay isolated in `:ui`; the background `TileService` process stays around ~6 MB PSS with `0 KB` GL/Graphics memory.
  - **Warm `su` shell with 45s idle auto-close:** Pre-warms when you pull down Quick Settings (`onStartListening`) and closes automatically when idle or on `onTrimMemory`.
  - **`<1 ms` fast display checks:** Supports `@display_size:` and `@display_density:` tokens reading `Settings.Global` / `Settings.Secure` directly without spawning `su`.
  - **Automatic `${PREV_DENSITY}` & `${PREV_SIZE}` capture:** Preserves your previous DPI/size override before toggling `ON` so toggling `OFF` (`${PREV_DENSITY:-reset}`) restores it cleanly.
- **Built-in Presets & Editor Tools:**
  - Live QS tile preview, 10 vector icons, collapsible Advanced Options (`su`/`sh`, require unlock, timeout), in-app script test console, JSON export/import, and Emergency Display Reset.
  - **Android 13+ One-Tap Pinning:** Uses `StatusBarManager.requestAddTileService` (**Pin QS**).
  - **Long-Press Editing:** Long-pressing any QS Creator tile in Quick Settings opens that slot's editor directly (`QS_TILE_PREFERENCES`).

## Requirements

- **Android 10+** (`minSdk = 29`, `targetSdk = 35`)
- **Root (`su`)** via Magisk, KernelSU, KernelSU Next, or APatch *(only needed for root-enabled tiles; non-root `sh` tiles work without root)*

## Quick Start

1. Install `QSCreator.apk` from Releases.
2. Open **QS Creator** and tap **Check Root** to grant `su` permission once.
3. Customize Slot 1 (or tap **+ New QS Tile** / **⋮ → Load Preset**), then tap **Pin QS** (Android 13+) or add the tile from the Quick Settings edit drawer.
4. Long-press any tile in Quick Settings anytime to edit its name, icon, or scripts.

## Building from Source

Requires Android SDK 35 and Gradle 8.13:

```bash
./build_qscreator.sh
```

The release APK is written to `out/QSCreator.apk`.
