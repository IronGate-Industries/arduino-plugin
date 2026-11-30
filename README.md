# Arduino plugin for IronC

An IronC runtime plugin for Arduino boards. It bundles the Arduino CLI setup and provides a board
manager, flashing, serial monitors, a plotter, build profiles, firmware history and hardware tests.

It runs as a separate Java process. IronC starts it from this folder with `java -jar dist/arduino-plugin.jar --runtime`,
and talks to IronC over JSON-RPC on stdin and stdout. It asks IronC for `openFile` (for compiler errors), `showMessage`,
and `getProjectRoot`. It needs the `ui`, `editor` and `project` capabilities, which the manifest declares.

## Setup

1. Download [`arduino-plugin.jar`](dist/arduino-plugin.jar) and install Java 21.
2. Run `java -jar arduino-plugin.jar`. The JAR installs itself and its embedded
   manifest and board data, then uses an existing bundled Arduino CLI or downloads
   the pinned CLI and verifies its checksum. Use `--skip-cli` if Arduino CLI
   is already on PATH, or `--target DIR` for a custom runtime plugin folder.
3. Restart an IronC build that supports the `panels` and `builds` capabilities
   and approve the plugin. Open the Build tab to install the core for your board
   (for example, `/core install arduino:avr` for an Uno).

Developers can rebuild with `./build.sh` or `./build.ps1`.

## How it appears in IronC

The plugin adds five tabs next to Terminal, Output and Problems in IronC's
terminal area: **Boards & Flash**, **Serial output**, **Build**, **History** and **Tests**.
Type `/plot` in **Serial output** to open the live chart for every active serial monitor.
Lines such as `temp:23.5 hum=40` use named signals. Numeric rows such as `1.2,3.4`
use column names. The chart shows elapsed time and keeps the latest 2,000 samples
per signal for up to 32 signals. Use the signal checkboxes to filter the chart.
Pause freezes the display while serial input continues. Clear resets the plot history.
Each tab takes typed
commands. Type `help` (or `/help` in the Serial output and Build tabs) to list them.

It also adds a run configuration type, **Plugin: Arduino: compile and flash**. Choose it from the Run Configuration
menu, then:

- **Build** compiles the `.ino` sketch in the open project for the first connected board with a board type set.
- **Run** flashes the explicit plan from the Boards & Flash tab. Add the intended boards and firmware to the plan first.

The plugin asks for `panels` and `builds` capabilities. IronC asks you to approve them once, and again after an update
changes the manifest.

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
| 8 | Multi-port serial monitor, timestamped and labelled | Done as one combined log in the Serial output tab. There are no per-port tabs. |
| 9 | Serial console: text or hex, baud, line endings, saved commands per board | Done. Hex and line-ending handling depend on `arduino-cli monitor`; not verified on hardware. |
| 10 | Reconnect the target monitor after flashing with its old settings | Done. Other monitors keep running. Not tested on hardware. |
| 11 | Log search and export | Done. |
| 12 | Serial plotter for numeric values, labelled per board and signal | Available in a separate window via `/plot`. |
| 13 | Build and upload; compiler errors open the source file | Done. Opens the file. The line number is not used, because IronC's `openFile` takes only a path. |
| 14 | Core and library manager, pinned versions, dependency list | Partial. Install, list and pins (`arduino-project.json`) are done. Headers are listed, but not matched to library versions. |
| 15 | Build profiles and matrix (flash and RAM per profile) | Done. |
| 16 | Sketch and examples browser | Partial. Creates a new sketch from a template. No examples browser yet. |
| 17 | Pinout and pin assignment checks | Partial. Board pin data for Uno, Nano and Mega (`data/boards.json`) and a checker for pin use against capabilities (`PinCheck`). No pin map UI yet. |
| 18 | Firmware history and rollback | Done. Keeps the last 20 builds with their board settings. Rollback checks the saved SHA-256 before reflashing. |
| 19 | Hardware-in-the-loop tests | Done. Flashes the plan, watches every board for pass or fail markers, saves JSON results. Not tested on hardware. |
| 20 | Hardware debugger (GDB/MI) | Partial. `GdbMi` client runs breakpoints, run, continue, backtrace and evaluate. Tested against host gdb only. Board debug probes not tested. No UI. |
| 21 | Board groups | Partial. `BoardGroups` stores named groups of boards. No UI. |
| 22 | Device topology | Partial. `Topology` stores edges and a circle layout. No UI. |
| 23 | Over-the-air upload | Partial. Builds the upload command for network ports (`Ota`). Not tested with a board. |
| 24 | Bootloader manager | Not built. |
| 25 | EEPROM manager | Partial. Reads and writes Intel HEX, hex dump, edit, export (`Eeprom`). avrdude read and write are not tested. |
| 26 | Flash memory inspector | Partial. Section listing from `size -A` (`FirmwareTools.inspect`). No UI. |
| 27 | Memory usage analyzer | Partial. Largest flash and RAM symbols from `nm` (`FirmwareTools.analyze`). No UI. |
| 28 | Firmware export | Partial. Copies build artifacts to a folder (`FirmwareTools.export`). No UI. |
| 29 | Firmware verification (readback compare) | Partial. Compares images (`Verify`). Readback with avrdude is not tested. |
| 30 | Peripheral configuration | Partial. Parses `TYPE name key=value` lines and writes setup code (`Peripherals`). No UI. |
| 31 | Protocol decoder | Partial. Finds framed packets and checks XOR or SUM8 checksums (`ProtocolDecoder`). Generic layout only. No UI. |
| 32 | Serial command macros | Partial. `Macros` defines and runs command sequences with delays. No UI. |
| 33 | Serial triggers | Partial. `Triggers` sends a line or raises a notice when a pattern matches. No UI. |
| 34 | Device health dashboard | Partial. Parses `HB key=value` lines, flags stale heartbeats and out-of-range values (`Health`). No UI. |
| 35 | Crash decoder | Partial. Finds addresses and decodes them with addr2line (`CrashDecoder`). Not tested on a real crash dump. |
| 36 | Firmware comparison | Partial. Symbol size differences between two builds (`FirmwareTools.compareSymbols`). No UI. |
| 37 | Dependency conflict detection | Partial. Architecture mismatch, duplicate headers and pin mismatches (`Conflicts`). No UI. |
| 38 | Offline development mode | Partial. Setting stored in `settings.json`. Not yet enforced by the install commands. |
| 39 | Custom board profiles | Not built. |
| 40 | Arduino IntelliSense | Partial. Writes `compile_commands.json` from verbose compile output (`CompileDb`). Not checked against an editor. |
| 41 | Firmware deployment reports | Partial. Deployment records to `deployments.jsonl` with HTML and CSV export (`Deployments`). Not yet written by the flasher. |
| 42 | Device configuration templates | Partial. Per-device key/value store and a generated C header (`DeviceConfig`). No UI. |
| 43 | Host-based unit testing | Partial. Compiles and runs host tests with g++ (`HostTests`). Not tested on a sketch yet. |
| 44 | Hardware simulator integration | Partial. Runs a user command template with `{elf}` and `{hex}` (`Simulator`). Output is not interpreted. |
| 45 | Custom boards | Not built. |
| 46 | Board capability comparison | Not built. |
| 47 | Lock file for builds | Partial. Writes `ironc-lock.json` data for cores and libraries (`Lock`). No command yet. |
| 48 | Forge hardware assistant | Not built. Needs a host API change in IronC. |
| 49 | USB connection diagnostics | Partial. Heuristic checks for ports, driver chips, serial numbers and Linux permissions (`Diagnostics`). No UI. |
| 50 | Deployment presets | Partial. Saves and resolves presets against connected boards (`Presets`). No UI. |

## What was verified

- 88 unit, feature, and end-to-end checks passed in the Linux workspace (`./build.sh test` runs the suites). The end-to-end tests run the real plugin code against a
  fake `arduino-cli` script. They cover build-once, per-board upload, retry of failed boards only, pausing and
  resuming a monitor, hardware-test verdicts and the profile matrix.
- A local IronC Linux runtime candidate loaded the built JAR, registered its five panels and build tool, and opened the Serial Plotter after receiving simulated monitor data.

## What was not verified

- A real connected board’s discovery payload. Arduino CLI 1.2.2 compiled an Uno sketch with the AVR core and returned an empty `detected_ports` list in the workspace.
- Any physical board, serial monitor behaviour, reset and reconnect timing, or hex and line-ending sending.
- Windows and macOS. The fetch script uses the `arduino-cli_<version>_<OS>_<arch>` asset names; check them if the download fails.

## Notes

- The plugin writes only JSON-RPC to stdout. Logs go to stderr, which IronC keeps in `plugin-logs/`.
- Several boards with the same serial number cannot be told apart. The plugin uses the first one it finds and says so in the Boards & Flash tab. Give boards nicknames to avoid this.
