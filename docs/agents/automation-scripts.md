# Game automation and scripts

Read for script logic, automation primitives, run wiring, gestures or reader integration.
Use [development](development.md) to choose an implementation per feature. Apply the rules for the paths involved.

## Current Kotlin modules

- Keep `libautomata/` game-independent and `scripts/` responsible for FGO decisions. Both stay Android-free.
- Define script preferences in `scripts/`, persist them in `prefs/`, and keep UI, services, Hilt and platform adapters in `app/`.
- Reuse `IFgoAutomataApi`. Send notifications and logs via `IScriptMessages` (`ScriptNotify`, `ScriptLog`). Localize user-facing text in `app/`.
- Use official Kotlin style and `kotlin.time.Duration`. Respect `PlatformPrefs` for wait and swipe multipliers and default similarity.

## Starting a run on Android

- `ScriptRunnerService` hosts `ScriptManager`. Bind the current `ScreenshotService` to a fresh Hilt `ScriptComponent` for each run via `ScriptComponentBuilder`. It is a child of `ServiceComponent`.
- Keep `@ScriptScope` state, geometry, frame caches and per-run engines isolated between runs. Check `LibAutomataModule` and `ScriptsModule` for bindings.
- For a new mode, connect its `EntryPoint`, `ScriptEntryPoint`, `ScriptModeEnum` and `ScriptManager.getEntryPoint`.
- Check `ScriptLauncher`, `ScriptLauncherResponse` and `ScriptLauncherResponseHandler`. Update `AutoDetect` only for auto-detected modes.

## Reading and acting

- Evaluate detectors on one frame in priority order. In `AutoBattle.loop`, choose the first matching handler inside `useSameSnapIn` and run it outside.
- Keep detectors free of gestures and state changes. Test priority when more than one detector can match.
- Do not nest snapshots or wait for a screen transition on a cached frame. Recheck on a fresh frame after input.
- When a required reading is uncertain, preserve that result. Follow the feature's retry, skip or stop rule. Never guess a target.
- Bound retries and transition waits by attempts or elapsed time. Keep long-running loops interruptible and avoid busy polling.
- Use named locations. See [coordinates](coordinates.md) and [server assets](servers-and-assets.md).
- Choose detector-specific overrides from [measured correct and wrong matches](coordinates.md#choosing-a-template-threshold) in the actual search region. Keep the evidence in the PR or QA record.
- For changes to gestures, capture or server detection, check both the default and Shizuku paths. Shizuku runs gestures, screenshots and server detection in a separate service without Hilt. It cannot pinch, so the weekly map zoom-out is unavailable there.
- Game-area preview and the server shown during calibration still depend on `TapperService`.

## Stopping and cleanup

- `EntryPoint.script(): Nothing` runs on a worker thread. Preserve the exit reason delivered through `scriptExitListener`.
- Use interruptible waits and `ExitManager` checkpoints. Pause waits for resume. Handle `ScriptAbortException` as a user stop.
- Keep expected stops distinct from failures. Preserve unexpected causes. Propagate coroutine cancellation to the owner of the operation.
- Close owned crops and copies with `use` or `finally`. Leave borrowed images and shared engines to their owners.
- Check cleanup on startup failure, completion, cancellation and restart. Follow `releaseEngines`, `releaseRunResources` and `AutoBattle.finishRun`.

## Reader integration and verification

- Keep game decisions separate from reader internals. For Rust readers use the script interfaces and app bindings.
- Check required readers before dependent actions. Avoid duplicating the same decision rules and thresholds across languages.
- Distinguish an unreadable value from an unavailable engine. Preserve engine-disabled builds and existing stop behavior.
- For native or binding changes read [Rust and Android](rust-native.md). Compare correctness, latency and memory on equivalent inputs when optimizing.
- Test changed paths, including relevant failure, timeout, interruption and repeat-run cases. Follow [verification](verification.md) for guard checks.
- Check affected behavior on KR and official JP. For assigned device QA follow [device safety](devices-and-safety.md), specify `--serial` and `--suite` for the current device and assigned checks, and use `--native` for engine checks.
- Report the suites run, passes, failures, skips and missing cases. Separate recorded-frame replay from the owner's live beta test.
- For support selection, bond or quest-item reader changes, include `support,bond,questItems` and the appropriate native flags in the QA assignment. For skill changes include both `skillLevel` and `skillLevelPanel`. Other engine paths include `npSqueeze`, `npType`, `giftBox` and `weeklyRoute`. Use `ocrProbe` and `nativeProbe` for engine probes.
- With `--native`, skipping a required native probe fails the run. For optional probes, a skip fails the run when the matching `--native-ort`, `--native-threads` or `--native-crypto` flag is set.
