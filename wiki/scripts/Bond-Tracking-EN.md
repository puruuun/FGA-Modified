# Bond Point Tracking & MAX Stop

**Options → Battle → Enable bond tracking** defaults to ON. Turning it off hides the **Bond points** block in the battle launcher and skips tracking and MAX stops. Saved per-config values are preserved and restored when turned back on.

<div class="manual-example guide-wide" markdown="1">

[![Bond Point Tracking & MAX Stop · Example · Korean UI](../img/guide/launch-KR.png){ width="720" }](../img/guide/launch-KR.png)

<div markdown="1">

**How it works · Korean UI**

<ol class="guide-flow"><li>Bond results</li><li>Stop on MAX enabled?</li><li>Exclude ignored slots</li><li>Stop on MAX elsewhere</li></ol>

Checking slot 2 ignores its MAX. With only the stop option on, FGA does not read or sum gains.

</div>

</div>

Configure it under **Play button → Battle launcher → Bond points** (below **Item auto-use**). Select a battle config on the left, choose tracking, MAX stop, and any character slots to ignore, then tap **OK** to save to that battle config. Tapping **Cancel** discards changes to bond settings. Supports KR and JP servers, preserving existing storage keys, values, copying, exporting, and importing. Tracking and MAX stop default to OFF.

- **Track bond point gains**: Sums base and bonus gains from left to right for **Character 1, 2, 3, 4, 5** on the post-quest bond result screen. `+4,748(+2,660)` adds `7,408`.
- **Stop when bond MAX is confirmed**: When MAX is confirmed for an unchecked character slot, stops on that quest's bond result screen without starting the next quest.
- **Ignore MAX for checked characters**: Check boxes below the horizontal row of character slots (**Character 1–5**). **Checking Character 2 ignores Character 2's MAX and keeps farming.** All slots default to unchecked for new configs. This option does not turn off point tracking.

**It does not read the pre-battle party screen or link slots to support positions.** Numbers refer to the five result-screen slots, not original party slots 1–6. Even if started from a quest start screen, mid-battle, or results screen, no prior party check is required. You are responsible for keeping party/result-screen order consistent. If you swap Servants mid-run, gains continue summing into the same result slot; stop and start a new run to track separately.

## Bond Stop During KR Log Collection

When starting a battle script on **the KR server while log collection is running**, that run gets bond **numbers** (points gained) from the log-collection responses. If log collection is auto-starting at script start, it waits up to 3 seconds and decides once for the run; toggling collection mid-run does not change this choice.

**Stop when bond MAX is confirmed** and level 10+ bond level-up stops still use **screen reading (OCR)** even during log collection, exactly the same as when log collection is off. Per-character MAX labels are confirmed on two consecutive frames, and the 1.2-second wait and result-advancing speed are unchanged. Slots checked in **Ignore MAX for checked characters** are excluded. Log-collection responses are not used for stop decisions. In this mode, bond point numbers are not read from the screen, and per-character bond totals are not shown on the exit screen; check per-Servant bond gains under **Log → Gains (log collection)**. The Screenshot Bond setting still applies as usual.

If only **Track bond point gains** is enabled (without MAX stop), the script skips screen reading and advances through result screens the same number of times as when bond tracking is off.

## Without Log Collection: Normal Results and Level-Up Popups

When a normal bond result screen is detected, it waits **1.2 seconds and then reads MAX icons and gain numbers on a fresh frame**. Because this waits for the game's number count-up animation, it is not shortened by the app's Wait Multiplier. Gains are read by the app's OCR recognition engine only. A gain that reads on the first frame is recorded from that one frame; only the slots that did not read are read again, 0.35 seconds apart (four frames at most in total). A slot the recognition engine finds blank in two consecutive reads is treated as empty and skipped. A MAX on a slot that would stop the run (a slot not in the ignore list) must show on two consecutive frames before it stops; a MAX on a slot that cannot stop the run is accepted from one frame. Re-seeing the same quest's screen does not double-count, and an unreadable slot never shifts the numbering of other slots.

On a bond level-up popup, obscured background gains and MAX markers are not read. Confirming a **reached level 10–16** to the right of the arrow stops the script even if the result slot cannot be identified. The reached level is read by the OCR recognition engine; when the engine cannot read it, bright digit width distinguishes single-digit vs. two-digit numbers. Level 10 or higher must still be confirmed 350ms later to stop; levels 9 and below continue.

If both the reached level and digit width remain unconfirmed, the popup is dismissed once. It does not skip the next popup, and normal result MAX checks and Screenshot Bond settings remain active. A stop where the slot could not be identified displays **Stopped after confirming a bond level-up to 10 or higher.** Check and adjust your party afterward. Obscured gains are recorded as missing; the script does not track current bond levels via gems or read NEXT numbers.

## Without Log Collection: Exit Screen Totals

Displays per-character totals for Character 1–5 along with read and missing counts for the current run. Starting a new run resets totals. Normal results already at MAX are recorded as 0 gain, whereas unreadable gains count as missing. If there are missing reads, the displayed total may be lower than the actual total earned.

Quests whose gains were obscured by a bond level-up popup are excluded from each character's missing count and shown on a separate line, `"Missing due to bond level-up popups: n quests"`. This line appears only when such quests occurred, and obscured gains are not recovered. Values already read before the popup appeared remain included in the read count.

Enabling either option advances result screens one at a time to ensure reading time. Disabling both restores the legacy result-tapping behavior. Enabling only MAX stop skips gain OCR and the exit totals display.

## When the recognition engine cannot read

Bond gains and the reached level on the level-up popup are read by the OCR recognition engine only.

- **When the engine cannot read a slot** (blurred or cut text, for example) that slot is "unknown" on this frame. Only that slot is read again on the next frame (0.35 seconds later); if none of the four frames reads it, that slot of that quest is recorded as **missed**. It is never filled with 0, an earlier value or a guess.
- **When the engine cannot be used** (a build without the engine, a model that could not be prepared or loaded, an engine error during the run) every gain of a column that is not MAX is recorded as missed, and the result screen is not held for more frames, since reading again cannot help (a watched MAX still gets its second frame). **The run does not stop and no message is shown.** MAX labels are matched as images, so **Stop when bond MAX is confirmed** keeps working. The reached level on a level-up popup becomes unknown, and whether it is 10 or more is decided by bright digit width alone (two consecutive frames must agree to stop).
- Why a value is missing (the engine's refusal reason, an engine error, or why the engine cannot be used) is written per slot in the `Bond` lines of the log. These lines are written **in beta builds only**, not in release builds.
