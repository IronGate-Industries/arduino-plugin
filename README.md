# Arduino plugin for IronC

An IronC runtime plugin for Arduino boards. It bundles the Arduino CLI setup and provides a board
manager, flashing, serial monitors, a plotter, build profiles, firmware history and hardware tests.

It runs as a separate Java process. IronC starts it from this folder with `java -jar dist/arduino-plugin.jar`,
and talks to IronC over JSON-RPC on stdin and stdout. It asks IronC for `openFile` (for compiler errors), `showMessage`,
and `getProjectRoot`. It needs the `ui`, `editor` and `project` capabilities, which the manifest declares.

## Setup

1. Install a JDK 21 (or any JDK that can run `-jar`, and is on PATH).
2. Fetch the pinned Arduino CLI (1.2.2), checked against the release checksums:
   - Windows: `powershell -ExecutionPolicy Bypass -File bundle\fetch-arduino-cli.ps1`
   - Linux / macOS: `sh bundle/fetch-arduino-cli.sh`
   It goes to `bundle/bin/`. If it is missing, the plugin uses `arduino-cli` from PATH.
3. Build the jar:
   - Windows: `powershell -File build.ps1`
   - Linux / macOS: `./build.sh`
4. Put this folder in IronC's runtime plugins folder, then approve it the first time IronC asks.

Cores and libraries are installed by the plugin itself (Build tab), into `cli-data/` inside this folder.
That step needs internet access. Tests: `./build.sh test` (Linux/macOS).

Run the window without IronC: `java -jar dist/arduino-plugin.jar --standalone`.

## Features

| # | Feature | Status |
|---|---------|--------|
| 1 | Board and port manager (model, serial, port, manual board type) | Done. Uses `board list --format json`, see the caveat below. |
| 2 | Nicknames that survive port changes | Done for boards with a USB serial number. Boards without one are keyed by port and will not follow a port change. |
| 3 | Multi-board flashing, one build per board configuration | Done. Verified with the fake CLI only. |
| 4 | Mixed firmware in one batch (sketch or prebuilt file per board) | Done. |
| 5 | Flash preview (board, port, firmware, build count) | Done. |
| 6 | Flash queue: concurrency limit, per-board state, retry only failed boards | Done. |
| 7 | Bootloader port tracking, asks which board when several match | Done. Waits up to 20 s. Not tested on hardware. |
| 8 | Multi-port serial monitor, timestamped and labelled | Done as one combined log. There are no per-port tabs. |
| 9 | Serial console: text or hex, baud, line endings, saved commands per board | Done. Hex and line-ending handling depend on `arduino-cli monitor`; not verified on hardware. |
| 10 | Reconnect the target monitor after flashing with its old settings | Done. Other monitors keep running. Not tested on hardware. |
| 11 | Log search and export | Done. |
| 12 | Serial plotter for numeric values, labelled per board and signal | Done as a basic line chart. Lines like `temp:21.5 hum=40` or `1.2,3.4` are read. |
| 13 | Build and upload; compiler errors open the source file | Done. Opens the file. The line number is not used, because IronC's `openFile` takes only a path. |
| 14 | Core and library manager, pinned versions, dependency list | Partial. Install, list and pins (`arduino-project.json`) are done. Headers are listed, but not matched to library versions. |
| 15 | Build profiles and matrix (flash and RAM per profile) | Done. |
| 16 | Sketch and examples browser | Partial. Creates a new sketch from a template. No examples browser yet. |
| 17 | Pinout and pin assignment checks | Not built. |
| 18 | Firmware history and rollback | Done. Keeps the last 20 builds with their board settings. |
| 19 | Hardware-in-the-loop tests | Done. Flashes the plan, watches every board for pass or fail markers, saves JSON results. |

## What was verified

- 60 unit and end-to-end tests pass (`./build.sh test`). The end-to-end tests run the real plugin code against a
  fake `arduino-cli` script. They cover build-once, per-board upload, retry of failed boards only, pausing and
  resuming a monitor, hardware-test verdicts and the profile matrix.
- The window starts under a virtual display, in both standalone mode and IronC mode.

## What was not verified

- The real `arduino-cli` output. The `board list --format json` shape was not confirmed from docs. The parser accepts
  `detected_ports` (with a nested `port`) and the flat `ports` shape. Check the first run against your CLI.
- Any physical board, serial monitor behaviour, reset and reconnect timing, or hex and line-ending sending.
- Windows and macOS. The fetch script uses the `arduino-cli_<version>_<OS>_<arch>` asset names; check them if the download fails.

## Notes

- The plugin writes only JSON-RPC to stdout. Logs go to stderr, which IronC keeps in `plugin-logs/`.
- Several boards with the same serial number cannot be told apart. The plugin then asks you which one to use.
