# Class Score +62 and Grand Score +16

<div class="manual-example" markdown="1">

[![Class Score +62 and Grand Score +16 · Example](../img/guide/preferences-EN.png){ width="320" }](../img/guide/preferences-EN.png)

<div markdown="1">

**Example**

Class Score +62 and Grand Score +16 are separate checks. Enable only +62 to check Class Score alone.

</div>

</div>

## Settings and passing conditions

Turn on **Require Class score +62** and **Require Grand score +16** independently under **Battle Configs → Support → Preferred Servants**. When both toggles are enabled, both conditions must be met. The Class toggle is shown with no Preferred Servant, and the Grand toggle is shown with no Preferred Servant whenever **Grand Servant** is turned on, because the game shows +16 only for Grand servants. With no Preferred Servant, any support that meets the condition is picked, together with any other condition that is set, such as Preferred CEs. Turning **Grand Servant** off hides the Grand toggle and stores it off; when it reappears it is off and the earlier value is not restored. Both toggles are included in copy, export, and import.

| Actual display | Class only | Grand only | Both enabled |
|---|---|---|---|
| +62/+16 | Pass | Pass | Pass |
| +0/+16 | Fail | Pass | Fail |
| +62/+0 | Pass | Fail | Fail |
| +16/+62 | Fail | Fail | Fail |
| Ordinary +62 | Pass | Fail | Fail |
| Ordinary +0, +23, +43 | Fail | Fail | Fail |
| Format or value undetermined | Must confirm Class `62` | Must confirm special display and Grand `16` | Must satisfy both conditions |

**When the Grand condition is on, `+16` in the compound Class/Grand display is strictly required.** When only Class is on, both ordinary `+62` and compound `+62/+16` are accepted. In a compound display, the value before `/` is checked as Class and the value after `/` as Grand. The Grand condition works the same way on the KR server. KR has no Grand score display yet, so until it does no support there passes a `+16` condition, and the list is refreshed or the **Fallback** mode applies.

Other conditions such as normal skills, NP, and CEs must also pass, and Append Skill checks always run last. This filter applies to **Preferred** selection. Because setting **Fallback** to **First** bypasses preferred conditions, set **Fallback** to **Manual** if you want the condition strictly enforced.

## OCR engine

Scores are read by the app's OCR engine only. When the engine is not sure of a number (cut off, low confidence, blank, a row covered by the band at the bottom of the screen, and so on), that support does not meet the condition and FGA looks at the next one. It is not read again another way.

When the engine reads a sign as a similar character, the text is corrected: a `+` read as a look-alike such as `-` or `÷`, and a `/` read as `1` (`+621+16` → +62/+16). When it cannot tell which it was, as in `+11+16` (`+1/+16` or `+11/+16`), the class score is left unknown and only the Grand score is used. Such a support then meets the Grand score +16 condition only, never the Class score +62 condition.

+62 and +16 are used even when the read is a little less certain. When the text falls short of the usual bar but its average confidence over all characters is at least 0.60 and the value is a class score of 62 or a Grand score of 16, only that value is used (from 1.8.6). Passing over a real +62/+16 support costs more than an occasional wrong pick. Every other value stays unknown, as before: a faint `+45/+16`, for example, is read with the class score unknown and a Grand score of 16, so it meets the Grand score +16 condition only. A cut field, a blank field, and text that does not fit the format or range are still never used.

When Class score +62 is on, or Grand score +16 is on, and the OCR engine cannot be used (a build without the engine, the model could not be prepared or loaded, an engine error), FGA stops before it enters a quest and shows an "OCR engine could not be used" message with the reason. It checks at the start of the script and before every tap on the quest list or Continue (the taps that can open the AP refill and spend an apple), so nothing is spent. If the engine is lost during a battle, it stops with the same message before the next quest is entered. If the engine is lost while a support is being chosen, or answers a read with an error, it stops at that row with the same message. It then chooses no support and does not refresh the list, scroll or switch to the **Fallback** mode. The engine is needed only when the selection mode is **Preferred**, or **Fallback** is Preferred and the mode can fall back (Manual never does). With these conditions off the engine is not needed.

In the log (`FGA.SupportScore`), every row the engine did not answer ends its `Support Class/Grand: …` line with `unknown: …` and the reason: `engine class=… grand=… display=…` says how the engine read each field (a value or why it refused it), `bottom_band …` a row covered by the band at the bottom of the screen and not read, `crop_size …` a row cut off by the screen edge. Check it when a support you wanted was passed over.

To have the support list itself show only matching supports while log collection runs, see [Support list filter](Support-List-Filter-EN.md).
