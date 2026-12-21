# Devices and game safety

Read before device queries, `adb`, installs, device QA or viewing a live game. Work only within the planner's assignment.

## Targets and permitted actions

- Choose a listed app player meeting the Android version and feature requirements from `adb devices -l`. Specify `adb -s <serial>` and runner `--serial` for the target. Verify the model and Android version first. Capture features need API 29 or higher and root mode requires root. If no listed target meets the need, ask the owner. Report the selected serial and model.
- Never target `emulator-5554`. Use the owner's connected tablet only on explicit request for installs, logs and read-only screenshots.
- Describe the screen and expected result for owner-run live checks. Never tap, swipe or start scripts in the game.
- Preserve shared connections. Use only a documented and approved connection procedure if a device is missing.
- Record the prior device state and verify restoration at the end of an assignment.
- Never spend apples, Saint Quartz or servant coins. Never unlock a locked append skill. The owner handles all actions in a live game. A read-only screen check or log is allowed only for the assigned scope.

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

## Recorded-frame replay scope

- For ordinary betas specify suites for the changed feature and direct dependents. Skill reader changes include `skillLevel,skillLevelPanel`.
- Check the full set before stable promotion, on migration-unit promotion into `main`, and for betas with upstream syncs or changes to shared transforms, `libautomata`, battle flow or shared templates.
- Specify `--suite` in `tools/device-qa/run.py`. For full coverage compare the union of actual results with `KNOWN_SUITES`. Defaults and help text do not establish coverage.
- Use `--native` for engine checks. Confirm required optional flags, fixtures and models. Record `--build` use and verify the tested APK's revision and engine inclusion.
- Report target and model, requested and run suites, passed, failed, skipped and unrun cases with reasons. Missing required checks leave coverage incomplete.
- List aspect ratios and servers still unverified. Record replay, APK launch checks and the owner's live beta results separately.

The [runner](../../tools/device-qa/run.py) keeps ten legacy default suites. Always specify the assigned set explicitly. Use `--suite all` for full coverage, then reconcile requested, reported, missing and unselected suites. Supply one current `--serial` and one comma-separated `--suite`. A custom `--cases` file is for one suite only. Use files with matching case labels. Missing files or text input are invalid. Do not count missing results or optional probes omitted by flags as passes.

## Screen shapes

Live failures have come from shapes the fixtures did not cover: 16:10 on the tablet, 21:9 and other
wide shapes on BlueStacks. When you reason about a reader or template bug, check 16:9, wide and
16:10 frames, and KR and JP. See [`coordinates.md`](coordinates.md) for the wide model.
