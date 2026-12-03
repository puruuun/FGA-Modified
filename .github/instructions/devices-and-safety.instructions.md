---
applyTo: "tools/device-qa/**,app/src/androidTest/**,build/orchestration/**"
description: Devices, adb limits and game-safety rules (never operate the game, never unlock appends, never spend apples or quartz).
---

Use any app player `adb devices -l` lists now and report which one ran (serial and model); never
touch `emulator-5554`; the tablet only when the owner asks. No adb server commands; agents never
operate the game.

Read [`docs/agents/devices-and-safety.md`](../../docs/agents/devices-and-safety.md).
