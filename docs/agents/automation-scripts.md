# Writing automation logic

## How a script run is wired (Hilt)

Two long-lived services: `ScriptRunnerService` (foreground service owning the overlay,
notification, and `ScriptManager`) and `TapperService` (AccessibilityService providing
gestures). With the "Use Shizuku" setting on, `app/.../shizuku/` replaces `TapperService`
and MediaProjection: gestures, screenshots and server detection go through a Shizuku
UserService that runs as the shell user in its own process, without Hilt. In the fork, the
game-area preview overlay and the server shown by the game-area calibration still come from
`TapperService`, and `ShizukuGestures.pinch` returns false (the user service injects one pointer
only), so the weekly route's map zoom-out does not run through Shizuku.

Each *run* gets its own Hilt component: `ScriptComponent` (`@ScriptScope`, child of
`ServiceComponent`, built via `ScriptComponentBuilder` with the live `ScreenshotService`
bound in). `ScriptManager` builds it, pulls the chosen `EntryPoint` out through the
`ScriptEntryPoint` Hilt entry point, runs it on its own thread, and tears the component
down at exit (`ScriptManager.releaseEngines` closes the run's Rust engine,
`ScriptManager.releaseRunResources` closes the `ScreenshotManager`, and `AutoBattle` closes its
own per-run images). Consequences:

- `ScriptScope` singletons (`Locations`, `ScriptAreaTransforms`, `ScreenshotManager`,
  `FgoAutomataApi`, …) are recreated per run, so screen-geometry values are computed once
  per run and cached.
- Adding a new script mode means: entry point class in `scripts/.../entrypoints/`, a getter
  on `ScriptEntryPoint`, a `ScriptModeEnum` value, and a branch in
  `ScriptManager.getEntryPoint`.
- Bindings for a run live in `app/di/script/` (`LibAutomataModule` for `libautomata`
  interfaces, `ScriptsModule` for FGO-level ones).

## Script structure

Entry points extend `EntryPoint` and implement `script(): Nothing`. `ExitManager` implements
stop/pause by throwing `ScriptAbortException` from inside wait/click primitives, which is why
`script()` never returns normally — exit and errors surface through `scriptExitListener`.

The dominant pattern (see `AutoBattle.loop()`) is a **map of screen detectors to
handlers**, evaluated in order inside `useSameSnapIn { }`, one action per iteration, then a
short wait. Order matters: earlier entries win. Detectors must be cheap image/color checks,
not stateful logic.

Mix in `IFgoAutomataApi` (delegating to an injected `FgoAutomataApi`) to get `prefs`,
`images`, `locations`, `messages`, plus the `Region`/`Location` extension DSL:
`images[Images.Menu] in someRegion`, `region.exists(pattern, timeout)`,
`region.waitVanish(...)`, `location.click()`, `duration.wait()`.

- **`useSameSnapIn { }`** caches one screenshot for the whole block. Any group of checks
  that must agree on a single frame has to be inside it; without it every `exists` takes a
  fresh screenshot (slow, and racy across animations).
- **User-facing text** never goes in `scripts/` (no Android `R`). Emit a
  `ScriptNotify`/`ScriptLog` through `messages: IScriptMessages`;
  `app/util/ScriptMessages.kt` maps it to a localized string, toast, or notification.
- Respect `PlatformPrefs` for wait, swipe and default similarity. Before changing an image
  check, [measure positive and negative matches](coordinates.md#choosing-a-template-threshold)
  in the actual search region. Keep any justified override local to the detector.
- For assigned reader QA follow [devices-and-safety.md](devices-and-safety.md). Specify the
  listed device with `--serial`, the affected `--suite` names and `--native` for engine reads.
  For changes to support selection, bond or quest-item readers, include and report this assigned group.
  Run `python tools/device-qa/run.py --serial "$serial" --build --native --suite support,bond,questItems`.
  Report skipped or unrun cases separately. Check both `skillLevel` and `skillLevelPanel`
  for skill changes. The other engine paths include `support`, `npSqueeze`, `bond`, `npType`,
  `giftBox` and `weeklyRoute`. `nativeProbe` and `ocrProbe` exercise the engine itself.
  With `--native`, skipping a required native probe fails the run. Optional probes
  become required when their matching `--native-ort`, `--native-threads` or `--native-crypto` flag is set.
