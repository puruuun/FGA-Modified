# Support NP Level Check

<div class="manual-example" markdown="1">

[![Support NP Level Check · Example](../img/guide/preferences-EN.png){ width="320" }](../img/guide/preferences-EN.png)

<div markdown="1">

**How it works**

<ol class="guide-flow"><li>Check OCR</li><li>Check ordinary criteria and NP level</li><li>Check append if requested</li><li>Restore normal display and select</li></ol>

A failed check moves to the next candidate. Missing OCR stops before entry. Choose manual fallback to keep criteria strict.

</div>

</div>

## How to configure

1. Under **Battle Configs → Support**, set **Selection Mode** to **Preferred** and open the **Preferred Servants** section.
2. Turn on **Check support NP level**. It is shown only when at least one Preferred Servant is chosen; Preferred CEs alone do not show it. This setting appears above the Append Skill settings.
3. Set **Minimum NP level** from `2` to `5` (`Lv.2 or higher` through `Lv.5 or higher`; `Lv.1 or higher` is omitted because every support satisfies it). Choosing `Lv.3 or higher` accepts `Lv.3`, `Lv.4`, and `Lv.5`, and rejects `Lv.1` and `Lv.2`.

The toggle starts off by default, and the initial minimum level is `Lv.5 or higher`. Turning the toggle off preserves your chosen minimum level. When importing a legacy config with `1`, the toggle starts off and selects `Lv.5 or higher` by default when re-enabled. When importing from Chaldea, a friend's NP level of `1` turns off NP level checking while keeping your saved minimum, and `2–5` turns checking on with that level. It is included in config copy, export, and import.

You can combine this with Preferred Servants, Preferred CEs, and Friend names. If you clear all Preferred Servants, the option is hidden and the stored check is turned off; choosing a servant again shows it off, and the earlier value is not restored. Friend-only restriction follows the existing **Friends Only** setting.

This filter applies to **Preferred** selection mode. If **Fallback** is set to **First**, it can bypass your preferred conditions; set **Fallback** to **Manual** if you want the condition strictly enforced.

## Execution order

When a candidate row is found, FGA first checks ordinary conditions: Servant, normal skills, score, CE, friend name, and NP level. If any of these fail, it moves on to the next candidate or page without checking Append Skills on that candidate.

Only for candidates that pass all ordinary conditions does FGA check Append Skills last. When Append Skill checking is enabled, it switches the skill display, reads the Append Skills, restores normal skill display, and then selects the support. If Append Skills fail, it restores the display and moves to the ordinary conditions of the next candidate. If the screen starts in Append display mode, the existing behavior of restoring normal skill display first before checking normal skills is preserved.

Score +62 and NP level checks run before Append Skill checks.

## Recognition method

- Uses the existing support row finder to locate a candidate, then searches for `Lv.` inside the NP name region without fixing the horizontal coordinate of the number.
- Crops only the detected `Lv.` and digit, and reads it with the app's OCR engine.
- If the engine confirms a level, it is used. Only when it does not does FGA search for the reference `Lv.` template again across several sizes and horizontally squeezed widths, and read the digit at that place with the engine once more.
- An ambiguous place or a clipped digit is not read. The confirmed `Lv.1`–`Lv.5` is compared against the configured minimum level; if no level is confirmed, the support does not meet the condition and FGA moves on to the next one. It is not read again another way.

Existing KR and English reference images are used, and the JP server uses the English defaults.

## When the OCR engine cannot be used

When the NP level check is on and the OCR engine cannot be used (a build without the engine, the model could not be prepared or loaded, an engine error), FGA stops before it enters a quest and shows an "OCR engine could not be used" message with the reason. It checks at the start of the script and before every tap on the quest list or Continue (the taps that can open the AP refill and spend an apple), so nothing is spent. If the engine is lost during a battle, it stops with the same message before the next quest is entered. If the engine is lost while a support is being chosen, or answers a read with an error, it stops at that row with the same message. It then chooses no support and does not refresh the list, scroll or switch to the fallback mode. The engine is needed only when the selection mode is Preferred, or the fallback is Preferred and the mode can fall back (Manual never does). With the check off the engine is not needed.

In the log, every row without a level ends its `Support NP: …` line with `unknown: …` and the reason: `fast=…`/`recovery=…` say why the engine refused the first read and the re-search read (or `screenEdge`/`outsideNameRegion`: the digit was cut off), `stopped=…` where the read stopped (`noRecoveryMatch`: no `Lv.` found, `ambiguous…`: the place was ambiguous).

To have the support list itself show only matching supports while log collection runs, see [Support list filter](Support-List-Filter-EN.md).
