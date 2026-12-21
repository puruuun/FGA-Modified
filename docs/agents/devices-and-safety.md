# Devices and game safety

Read this before any `adb` command, any run of `tools/device-qa/run.py`, any APK install, or any work
that looks at a live game screen. These rules come from the owner; breaking one has cost real
in-game resources or a working emulator before.

## Devices

Serials are not fixed: the same app player can show up under another serial after the adb server
restarts (MuMu has been both `127.0.0.1:16416` and `emulator-5556`). Pick devices by what `adb
devices -l` lists now, not by a serial written in a prompt or in this file.

- **BlueStacks** on the work PC runs FGO (KR and JP), logged in, with FGA installed. Its usual serial
  is `127.0.0.1:5555`, model `PIXEL_2_XL`. If no adb device is BlueStacks, the only allowed fix is
  `adb connect 127.0.0.1:5555`.
- **MuMu Player 15** on the work PC: Android 15, model `SM_A528B`, rooted with KernelSU, FGO KR and
  JP installed. Seen as `127.0.0.1:16416` or `emulator-5556`.
- **`emulator-5554`** is not ours to use: never install to it, read from it or send it commands.
- **The owner's tablet** (Lenovo Legion Y700, 3040×1904, 16:10, serial `HA29GCWH`) is used only
  when the owner has connected it and asks for it. Then installs, logs and read-only screencaps are
  allowed.

### Choosing the device (owner decisions, 2026-11-16 and 2026-12-03)

For device QA and beta installs, pick by yourself any app player that `adb devices -l` already lists
(BlueStacks, MuMu, …), except `emulator-5554` and the tablet, as long as it meets what the check
needs: capture features need Android 10+ (API 29), the root capture mode needs root. Check `getprop
ro.build.version.release` first. Ask the owner only when the check needs a device that is not
connected, for example Android 15 or root while MuMu is off.

Pass the serial you picked to every command (`adb -s`, `run.py --serial`), even when a prompt names
another one. Say in the report, and in the message to any session that shares the device, which
device ran the check: the serial as listed and the model.

## adb

Several agents share one adb server. Never run `adb kill-server`, `start-server`, `disconnect`,
`usb`, `tcpip` or `reconnect`. Always pass `-s <serial>`.

- **Never install with a forced ABI on an emulator** (`adb install --abi …`, `pm install --abi …`).
  On 2026-11-18 three such installs on BlueStacks each broke its package service; the third took
  the system services down for a while and left the launcher on screen, which closes a running
  game. 32-bit ARM is checked on a real 32-bit device or not at all.
- **A command that hangs, breaks the connection or makes a service disappear is not retried in
  another form.** Stop, check with read-only commands that the device is back (`getprop
  sys.boot_completed`, `service check package`), and report what was run. The second and third
  attempt above were the mistake, not the first.
- **Remove what you pushed.** Files copied to a device for a check (APKs under `/data/local/tmp`,
  dumps under the app's files folder) are deleted when the check is done. Fixtures under
  `/sdcard/Download/fga-device-qa/` stay.
- **Undo a proxy or certificate you set before you finish.** A PC recording (#132) sets a global
  HTTP proxy and may inject a CA; each needs the owner's yes that day. To clear the proxy, run
  `settings put global http_proxy :0` and delete `global_http_proxy_host`,
  `global_http_proxy_port`, `global_http_proxy_exclusion_list` and `global_proxy_pac_url`. Deleting
  only `http_proxy` looks clean while the device runs, but at the next reboot the leftover host and
  port become the proxy again and cut every app off the internet (MuMu, 2026-12-07). Check that
  `settings get global http_proxy` answers `:0` or `null` and the host and port keys `null`. An
  injected CA is gone after a reboot: tell the owner the device needs one.

## The game

- Agents never operate the game. Taps, swipes and script runs on a live game are the owner's.
  Read-only screencaps and logcat are fine. The owner may have the game open while you work.
- The one exception, and only when a task explicitly asks for a live run: the test quest
  Main Record → Fuyuki → 미확인 좌표 X-A (AP 3), on naturally recovered AP.
- Never use apples or Saint Quartz, never spend servant coins, and never unlock a locked append
  skill, not even in a test.
- Device QA (`tools/device-qa/run.py`) replays recorded frames through the product code and does not
  touch the game. Its scope per beta is set in [`agent-team.md`](agent-team.md).
- Pass `--serial <serial>` and the assigned `--suite` names. For a full run use
  `--suite all` explicitly. Omitting `--suite` runs the original ten. Use `--native`
  for engine coverage. Check requested suites against reports, then account for
  skipped cases, optional flags and missing summaries separately.

## Screen shapes

Live failures have come from shapes the fixtures did not cover: 16:10 on the tablet, 21:9 and other
wide shapes on BlueStacks. When you reason about a reader or template bug, check 16:9, wide and
16:10 frames, and KR and JP. See [`coordinates.md`](coordinates.md) for the wide model.
