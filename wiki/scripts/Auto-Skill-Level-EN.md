# Auto Skill / Append Skill Upgrade

**On the Skill Enhancement / Append Skill Enhancement screen with a Servant already selected, this script repeatedly upgrades each slot up to its configured target level. Enhancing consumes QP and materials irreversibly. For your first test, use one slot with target = current level + 1.**

<div class="manual-example" markdown="1">

[![Auto Skill / Append Skill Upgrade · Example](../img/guide/skill-EN.png){ width="320" }](../img/guide/skill-EN.png)

<div markdown="1">

**How it works**

<ol class="guide-flow"><li>Select a slot</li><li>Read its level</li><li>Enhance below target</li><li>Check the new level</li></ol>

At target or with no reliable reading, skip confirmation and move on. Try one slot and one level first.

</div>

</div>

Supports the KR and JP servers only.

## How to Start

1. In the game, open **Enhance → Skill Enhancement** (or **Append Skill Enhancement**) and **select a Servant first**.
2. Tap the FGA Play button. The script inspects the instruction text above the material list on the middle-left of the screen (`스킬 강화에 필요한 아이템` / `어펜드 스킬 강화/해방 시 필요 아이템`, or `スキル強化に必要なアイテム` / `アペンドスキルの強化/解放に必要なアイテム` on JP) to automatically detect whether you are on Skill Enhancement or Append Skill Enhancement. The top-right title banner is no longer used.
3. In the setup dialog, set the **target level** for each slot and tap **OK**.

If no Servant is selected (the top-left lacks the `서번트 재선택` / `サーヴァント再選択` button), no setup dialog is shown; it only displays `"No servant is selected. Select a servant on the skill enhancement screen first."` and exits.

## Settings

| Item | Default | Behavior |
|---|---|---|
| Skill Enhancement slots 1–3 | **Off (0)** | Target level 1–10. If the current level is already at or above the target, the slot is left untouched. |
| Append Skill Enhancement slots 1–5 | **Off (0)** | Same as above. Locked slots are skipped even if a target is set. |

If all slots are off, the **OK** button is disabled. Every time the setup dialog opens, **all slots start at Off (0)** and chosen targets are not saved. You must set your targets each time you run the script.

## Behavior and Safeguards

### Beta Only: Check Level Reading Only

To compare panel and dialog level readings without spending materials, select a Servant on the Skill/Append Enhancement screen, tap the FGA Play button, and check **Check level reading only (no enhancement)**. Target levels are ignored and every slot—starting with slot 1—is checked once from left to right. This option always defaults to unchecked and is not saved. It is not present in Stable builds.

Locked slots are never unlocked. Any slot showing a lock icon is not tapped, and if after selecting a slot the panel read detects an Unlock button or lock evidence on the panel, nothing further is tapped. For remaining slots, it taps the Enhance button, reads the confirmation dialog, and **always cancels**. Even when the panel reads 10, it still attempts the dialog comparison. Any unexpected dialog is also canceled, and if canceling fails, the entire run aborts. Confirmation of enhancement is blocked in code. If no confirmation dialog appears, it logs `max` or `no-response` depending on whether the Max Level button is visible. Insufficient materials are not distinguished separately.

- **Append panel reading**: Reads each Append slot first using its own sample (requiring score 0.70, margin 0.10, two-color agreement, and no conflict with a confirmed read from another slot's sample), falling back to secondary yellow/gold digit reading if needed; if both abstain, it skips using the panel read.
- **One-side dialog inference**: If only one side of the confirmation dialog (current or next) is reliably read, the other side is inferred as **next = current + 1** and logged as `dialog=9(inferred)` or `dialog=8(next-inferred)`. When both sides are read and non-consecutive, inference never overwrites them, and any read or inferred current level of `0` cancels to prevent unlocking.

The exit dialog and `SkillLevel` log record one line per slot as shown below. `slot` is 1-based, and Append slots also show `score`/`margin`.

```text
slot=1 panel=3 dialog=unread verdict=panel-only reason=cancelled score=0.9 margin=0.2
```

| verdict | Meaning |
|---|---|
| `match` / `mismatch` | Both readings match / differ |
| `panel-only` / `dialog-only` | Only panel / only dialog was read |
| `both-unread` | Neither could be read |
| `no-dialog` | No dialog after tapping Enhance (`reason=max` or `no-response`) |
| `locked` | Locked |

With `both-unread` the line ends with `unread=[panel: …; current: …; next: …]`: what the panel and the dialog's current and next reads gave, or the OCR engine's reason for a read it could not make (see "When a level cannot be read" below).

`panel=abstain:<reason>` means panel reading abstained, `dialog=unread` means no valid level was read from the open dialog, and `dialog=-` means the dialog did not open or was not opened. `reason=unexpected-dialog` means the dialog was canceled because it was not an enhancement confirmation dialog, and `cancel-failed` means the run stopped because canceling failed.

**If you get `mismatch` or `both-unread`**, please send: app version, KR/JP server, Skill/Append mode, slot number, actual level, screen resolution, raw screenshots of the enhancement screen showing the selected slot and (if possible) the confirmation dialog, plus the full `SkillLevel` log and exit summary from that run. Do not tap Confirm enhancement to reproduce it.

### Normal Enhancement

For each slot, the script repeats the following:

1. If a lock icon is visible, skip the slot. Otherwise, tap the slot icon to select it and wait for the screen to settle. When the same slot is enhanced again, the slot icon is tapped again only when the slot is no longer shown as selected.
2. Read the selected slot's panel level and check for the Unlock button and panel lock evidence. If locked, skip the slot.
3. If the panel reads 10 reliably, stop that slot with `"max level"`; if at or above the target, `"target reached"`; if not exactly 1 higher than the level before the previous enhancement, `"level did not go up, stopped"`. In these cases, the Enhance button is not tapped. Ambiguous panel values are not used.
4. Check right before tapping that the button is not an Unlock button, then tap the bottom-right button **position**. After **waiting 0.4 s**, wait up to 2 s for the enhancement confirmation dialog. If none appears, finish the slot with `"max level"` if the max-level button is visible, or `"cannot enhance"` otherwise—except if the previous confirmation already reached the target, in which case `"target reached"` is kept. Insufficient materials, QP, or coins are not distinguished separately. In a dialog verified to have an enhancement title, read `Lv.<current> › Lv.<next>` and compare with the panel; if they differ, cancel. If dialog current 1–9 and next = current + 1 are confirmed, use those values. If only one side is confirmed, infer the other by ±1; if neither side can be read but the panel is reliable, use panel current and current + 1. If the panel is ambiguous, rely on the dialog alone. Confirm is tapped **only when** the chosen current level is **less than the target** and, after the first enhancement, **is exactly 1 higher than before the previous enhancement**.
5. **After Confirm or Cancel**:
   - When **Cancel is tapped** upon reaching the target, **wait 0.4 s** before moving to the next slot; no extra delay is added after tapping Confirm.
   - After Confirm, tap the top-right title area every 0.5 s to skip the animation and result screen, waiting up to 20 s for the skill enhancement screen to return (stops if exceeded).
   - If the connection error dialog's retry button (KR `다시 시도`, JP `やり直す`) appears during this wait, tap it up to 3 times and restart the 20 s count; if it appears a 4th time, stop without tapping it.
   - In Skill mode, if during this wait the instruction text is visible while the `서번트 재선택` / `サーヴァント再選択` button is absent on two consecutive checks (0.5 s apart), it stops right there with the deselected reason below—because the game deselects the Servant once all three skills reach level 10. Append mode is unchanged.

For temporary welfare Servants joining for a limited time, an extra notice dialog appears before the enhancement confirmation dialog. When that dialog's right button (`실행` / `実行する`) is visible, it taps it to proceed (whenever visible, same as upstream FGA's Servant enhancement), and then applies the same level checks above to the subsequent enhancement confirmation dialog. If another dialog appears without the confirm/execute button, it cancels without confirming. Verified on JP and KR servers; recognition reuses the same `실행` / `実行する` button image as limited-time Servant level-up.

Safeguards:

- **The Unlock (`해방` / `解放する`) button is never tapped under any circumstances.** Append slots are checked via the lock icon, panel lock evidence, and button text. Button text is re-checked right before tapping. If `0` is read in the confirmation dialog, it cancels even if a panel value exists.
- **It never exceeds the target level.** Confirm is tapped only when the current level is strictly below the target.
- If neither panel nor dialog can be read, if the two confirmed readings disagree, or if the chosen current level is not exactly 1 higher than before the previous enhancement, it does not confirm and stops that slot. Any open confirmation dialog is canceled.
- If an unknown confirmation dialog (not titled as enhancement) opens, it cancels.
- Saint Quartz, apples, and shops are never used. It will not farm or acquire materials or QP for you.

## Exit Messages

At exit, each slot displays `Slot N: Lv.<start> → Lv.<end> (target <target>) <step>: <reason>`.

| Reason | Meaning |
|---|---|
| `target reached` | Raised to the target level, or already at or above the target. |
| `max level` | Already Lv. 10 and cannot be raised further. |
| `cannot enhance` | No confirmation dialog appeared. Materials, QP, and coins are not distinguished separately; check the game screen. |
| `locked, skipped` | Locked Append slot. It was not unlocked. |
| `level not read (panel: …; current: …; next: …), not enhanced further` | No read of the panel or the dialog determined the level, so the slot was not confirmed and the dialog was canceled. The parentheses give what each read gave or why it gave nothing (see "When a level cannot be read"). The other slots go on. With `inferred 0`, as in `current: Blank, inferred 0`, the current level was not read and the next was 1, so the current was inferred as 0; the dialog may unlock the slot, so it was canceled. |
| `the dialog showed Lv.0, canceled without enhancing (never unlocks)` | The dialog itself showed 0. It may unlock the slot, so it was canceled without confirming. |
| `panel and dialog levels differ, canceled` | Canceled because the two readings differed. Do not auto-retry; check the actual level in-game and send the diagnostics listed below. |
| `level did not go up, stopped` | Confirm was tapped, but the level did not increase. Check the game screen. |
| `unexpected dialog, canceled` | Canceled because it was not an enhancement confirmation dialog. |
| `the game did not return to the enhancement screen` | Did not return within 20 seconds after the animation. Check the game: an enhancement may already have happened. |
| `connection errors kept happening, stopped` | Stopped after the connection error dialog's retry button appeared 4 times following Confirm. Check the game screen: an enhancement may have happened. |
| `all skills reached level 10 and the game deselected the servant.` | All three skills reached level 10 on the last enhancement and the game deselected the Servant. Enhancement is complete. |
| `off` | Slot target was left at 0 (Off). |

The overall message begins with one of: `Finished.`, `No servant is selected…`, `The skill / append skill enhancement screen is not showing. Stopped.`, `Every slot is off. Nothing to do.`, or `Stopped by the user.`.

When the OCR engine cannot be used (model preparation or loading failed, an engine error), the levels cannot be read, so the run stops with an "OCR engine could not be used" message and the reason before it presses Enhance. If the engine is lost during the run, or it answers a read with an error (even when it is still loaded), the run stops at that level read with the same message and never presses confirm. It does not carry on with another reader.

### When a level cannot be read

The skill panel's `Lv. N/10` and the dialog's current and next levels are read by the OCR engine alone (the Append panel is read separately from the digit shapes). When a digit is blurry or unclear and the engine is not sure of a read, that read is "not read", not an error: QP is never spent on a guessed level.

- When the other reads determine the level, the slot goes on as before: an unread panel with a consistent dialog, one dialog side inferred as ±1 from the other, or a reliable panel level when neither dialog side was read. The panel/dialog mismatch check and the dialog `0` check are unchanged.
- When the current level is not read and the next is 1, the current is inferred as 0 and the zero check (never unlock) cancels the slot without confirming. The exit message then shows the engine's reason and the inferred value, as in `current: Blank, inferred 0`, so it is told apart from a 0 the dialog itself showed.
- When no read determines the level, the slot is **not confirmed**: the dialog is canceled and the run moves to the next slot. This also holds on a later round after the slot was already enhanced; confirm is not pressed again for that slot.
- The exit message shows what each read gave or the engine's reason, for example `level not read (panel: LowConfidence text='Lv.9/10'; current: Blank; next: 5), not enhanced further`. The reasons are `Blank` (empty), `LowConfidence` (not sure enough), `Format` (not a level number), `Range` (a level that cannot be), `CropSize` (the cut area has the wrong size); `text='…'` is what the engine saw.
- Check that slot's level in the game and run again if needed. If it keeps happening, report it with the diagnostics below.

## Diagnostic Logs

The log tag is `SkillLevel`. Even in beta, it writes INFO logs, recording slot selection, panel reading, Enhance tap, dialog presence, current/next levels, confirm/cancel, and skip/return step by step. Stop messages and per-slot summaries also show the step: **Select / Enhance / Dialog / OCR / Confirm / cancel / Skip / return**.

When screen detection fails and stops with `WrongScreen` / `NoServantSelected`, or when auto-detection runs on KR/JP, it logs one line with the instruction label scores. Please include this line when reporting (`<0.30` means score is below 0.30).

```text
scores label-append=1.000 label-skill=0.680 reselect=1.000 detected=Append
```

```text
adb -s 127.0.0.1:5555 logcat -s SkillLevel
slot=1 step=ocr current=3 next=4
slot=1 step=ocr panel=3 dialog=3 source=both score=0.9 margin=0.2
slot=1 step=confirm action=confirm
slot=1 step=skip return=true
stop slot=1 step=ocr reason=Reached
summary slot=1 step=ocr target=4 start=3 end=4 reason=Reached
```

Even on errors or manual stops, the summary for the active slot is preserved. `slot` is 1-based; `slot=0` in pre-start checks means no slot had started yet. If an error occurs, collect logs using the command above and verify the actual enhancement result in-game.

Each round logs `panel=<level|abstain:<reason>|locked> dialog=<level|unread> source=<dialog|panel|both>`, and Append slots also log panel `score` and `margin`. `abstain` means panel reading was not used. For rounds that stopped before opening the dialog, `dialog=unread source=panel` means the dialog was not read. Rounds where both failed to read still log `source=panel`, without enhancing; such a round also logs `slot=1 step=ocr unread panel: …; current: …; next: …` with what each read gave or the engine's reason. The diagnostics records (`skill-level-engine`) keep each read's engine answer and `unknownReason`.

**If a mismatch occurs**, send the app version, KR/JP server, Skill/Append mode, slot number, target and actual levels, screen resolution, raw screenshots of the enhancement screen showing the selected slot and (if possible) the confirmation dialog, plus the full `SkillLevel` log and exit summary from that run. You do not need to press Confirm enhancement to reproduce the dialog.

## Known Limitations

- When a semi-transparent confirmation dialog cannot be reliably read, FGA falls back to a reliable panel level (1–9) when available. When both readings are confirmed, they must agree; otherwise it cancels without enhancing. A digit the engine could not read is never read again another way (such as a digit `9` shape match).
- Depending on screen aspect ratio and resolution (such as Append slot 4 on 16:9), panel reading may abstain; whenever readings are uncertain or disagree, the script safely cancels or stops rather than guessing.
