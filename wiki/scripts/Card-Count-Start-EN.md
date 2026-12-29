# Command start by Servant cards

FGA selects the **first matching condition from the top** using the frontline’s face cards. Multiple conditions can target one position. The chosen command starts that turn and the selection stays in effect for the battle.

**Auto Skill → config → Command start** → **Read command cards, then branch commands by condition**.

<div class="manual-example" markdown="1">

[![Two conditions for position 1 after the pre-command a,](../img/guide/command-EN.png){ width="350" }](../img/guide/command-EN.png)

<div markdown="1">

**Example · Two conditions for position 1**

1. Enter `a,` in the dashed box. Use skill a and a normal attack on turn 1, then check on turn 2.
2. Set condition 1 to **at least 2 B** and condition 2 to **at least 1 B AND at least 1 Q**.
3. Enter a command for each condition. Move the one you prefer to the top.

| Position 1 | Result |
|---|---|
| B · B · Q | Both match. **Condition 1** wins. |
| B · Q | **Condition 2** |
| B · A | Attack normally. Check next turn. |

B means Buster, A Arts and Q Quick. Other cards belong to other Servants. Shuffle and stun are off, with unlimited waiting.

</div>

</div>

## Decision flow { #decision-flow }

![Flow of the command start conditions](../img/command-start-flow-EN.svg)

**If commands have not started**

- **Cards** — FGA reads up to twice more for malformed slots or an unknown owner or color on a usable card. If the five slots are still incomplete it stops without attacking. With all slots present, it excludes unknown and stunned cards from counts.
- **No match** — FGA stops if every target position is empty or no more waits are allowed. Otherwise, the optional first-check shuffle can run once and trigger a recheck. If still unmatched, FGA attacks normally and checks next turn.
- **Wait limit** — With one skip allowed, the hand after that skip can still start commands. Zero means unlimited.

## How to configure

Turn branching off to use Basic mode. When it is on, the following settings are available.

1. **Before the conditions**: one row for a command to run before any condition is judged. **Edit** opens the Skill Maker. Leave it empty to judge from the first turn of battle (see "Command before the conditions" below).
2. **Checked from the top; the first met condition starts**: the list of condition cards. There is no upper limit.
    - A collapsed card is one line, such as "Condition 2 · Position 1 B 1 or more and Q 1 or more". Tap it to expand or collapse.
    - An expanded card shows the **target** (Position 1/2/3), the card condition rows, **Add card condition**, the **AND / OR** toggle only when there are 2 or more rows, and Move up, Move down, Copy and Delete. Delete is hidden when only one condition exists.
    - **Add condition** at the bottom creates a new condition: target position 1, Any 2 or more, AND, with an empty command and card priority.
    - Moving, copying or deleting a condition moves, copies or deletes its command and card priority with it. A copy is added at the bottom.
3. **When no condition is met**: the maximum skipped turns (**0 = Unlimited**) and the stun settings for skipped turns.

Commands and card priorities are edited in their original boxes. In Read command cards, then branch commands by condition those boxes grow with the number of conditions, and each entry title carries the condition number and summary (for example "Condition 2 · Position 1 B 1 or more and Q 1 or more"). **Spam mode** and **Shuffle cards** are shared by all conditions. The basic setting and condition 1 use the same stored values. Turning off the mode toggle keeps the saved conditions.

## Command before the conditions

When battle starts, the command before the conditions runs on the real wave and turn, with no shifting. When the wave changes, the remaining turn steps are skipped as they are today.

- **The first judgement is made on the card screen of the turn where this command ends.** A **Next Turn** or **Next Wave** written at its end is part of the command.
    - `a`: skill a on turn 1, then the judgement on that turn's card screen.
    - `a,` (a, then Next Turn): skill a and a normal attack on turn 1, the judgement on turn 2. With an NP written, as in `a4,`, that NP is used on turn 1.
    - `a,#,` (a, then Next Wave): skill a on wave 1 turn 1, normal attacks until wave 1 ends, the judgement on wave 2 turn 1.
    - A command of passes only, such as `,`, also works: a normal attack on turn 1, the judgement on turn 2.
- **The attack part of the judging turn (NP and cards before NP) is not used.** On that turn only its skills are used; the judgement result decides that turn's attack. The edit screen shows the same note.
- Turns before the judging turn attack as written (written NPs are used; NP Spam is not).
- If a wave change makes it end after it has already attacked that turn, the first judgement is made on the next turn's card screen, with no actions from this command on that turn.
- When a condition is met, its command starts from the beginning **on the same turn**. If none is met, FGA attacks normally and from the next turn only the conditions are judged again. This command never runs again in the run.
- Turns of this command are **not counted as waiting turns**; waiting turns count from the first judgement. The **turn-limit retreat** does count them, because they are turns actually played (only waiting turns are subtracted).
- Normal attacks during this command and while waiting use condition 1's card priority. Which entry they use is described in "Card priority entries" below. Scheduled skills, NPs, Spam and the old automatic shuffle are held while it runs.
- If the battle ends before it finishes, "command not executed" is recorded. Basic mode ignores the stored command.
- When you edit this command in the skill maker, a Next Turn or Next Wave at its end is saved as written, even without an NP.
- When you edit a condition's command while this command is set, the wave and turn shown at the top right start from where this command ends. The wave adds the Next Waves of this command, and the turn adds all of its Next Turns and Next Waves. For example, with `a,` the condition's command starts at wave 1 turn 2. Only the display changes; the saved command is the same.

### Card priority entries

With Card Priority split by wave the entry is a wave; split by turn it is a turn counted across the whole battle. Chain Priority, Brave Chains and Rearrange Cards use the same entry. Turns you pass on purpose in this command follow the entries you intended; turns passed because no condition was met are not counted.

| Part of the battle | Setting used | Entry |
|---|---|---|
| Turns of this command | Condition 1 | The actual position |
| Waiting turns (no condition met) | Condition 1 | Fixed at the first judgement |
| After condition N is met | Condition N | Continues from the first judgement (waiting turns are dropped) |

![Turns when condition 2 is met after one waiting turn](../img/command-start-turns-EN.svg)

- Turn example: with `a,b,` turns 1 and 2 use `TURN 1` and `TURN 2`, and turn 3 is judged. If turn 3 waits and turn 4 meets a condition, turns 3 and 4 use `TURN 3` and turn 5 uses `TURN 4`.
- Wave example: if the first judgement is wave 2 turn 2 and, after one waiting turn, a condition is met on wave 3 turn 1, wave 3 uses the `WAVE 2` entry and wave 4 uses `WAVE 3`.
- Without this command the first judgement is wave 1 turn 1, so the turn where a condition is met uses `TURN 1` / `WAVE 1`, as before. Waiting attacks use `TURN 1` / `WAVE 1` even after a wave change.
- The condition's skill command still starts from its beginning where the condition is met (see "Shifting waves and turns").

## Card condition rows

A row has the form `[Any/B/A/Q ▾] [at least / at most ▾] − N +`. **At least** takes N of 1–5, **at most** takes N of 0–5.

- **Any** is the target's total usable card count; B/A/Q are Buster, Arts and Quick counts. Each row picks its kind and direction freely, and the same kind and direction may be used more than once. Each row is judged on its own and the rows are combined with AND/OR, so overlapping rows such as "Any 2 or more" and "Any 1 or more" are judged correctly. You can also make a range such as "B 1 or more and B 2 or fewer". A condition has at most 8 rows.
- **AND** needs every row, **OR** needs one or more. If the rows are all empty, it counts as **Any 1 or more**. The last remaining row cannot be removed.

![Which cards a condition counts](../img/command-start-count-EN.svg)

| Rows | Start condition |
|---|---|
| Any 2 or more | The target has 2 or more cards |
| B 1 or more + Q 1 or more (AND) | At least one Buster and one Quick |
| B 2 or more + Q 2 or more (OR) | 2 or more Busters, or 2 or more Quicks |
| B 1 or more + B 2 or fewer | 1 to 2 Busters |
| Q 0 or fewer | The target has no Quick |

Waiting notifications and logs show each condition's number, target position and actual color counts (for example **B1 A0 Q0**).

## Targets are frontline positions

"Position 1/2/3" is the Servant standing in the first, second or third frontline position, from the left, at the moment of the check. It is not the Servant of the original party slot.

- If an order change in the command before the conditions swaps position 3 with backline Servant 4, "position 3" then reads Servant 4's cards. If a target dies while waiting and a backline Servant comes in, judgement continues with the new Servant. The arrangement at the time of each check is used, including every waiting turn and the recheck after the first-judgement shuffle. FGA follows the order changes and swaps it performed itself.
- The same Servant can be targeted by several conditions. They are judged from the top, so the first met condition wins.
- **Empty position**: if the party has fewer than 3 Servants or the backline is also dead, that position's cards count as 0. An "at most" row (for example "position 3, Any 0 or fewer") is met then; an "at least" row is not.
- **Cards that cannot be used (stun and so on)**: unusable cards, including cards blocked by a color seal, are not counted as the target's cards. Both "at least" and "at most" rows count usable cards only, and no condition is left out of the judgement. For example, if all of the target's cards are unusable, it counts as 0 cards and an "at most 0" condition is met.
- **Cards that cannot be read**: cards whose Servant or color is unknown are re-read up to two more times, and the ones still unknown are treated as nobody's card. A position whose Servant is unknown is treated as holding 0 cards. So if all five cards are unusable or unread, an "at most 0" condition is met and starts. Avoid parties whose cards get blocked like this.
- If every condition's target position is empty and no condition is met, the script stops. A party of one or two Servants with only "at least" conditions on the empty position also stops this way even without a wipe. An "at most" condition on the empty position can still be met and start.

For existing configs, results differ only when a target dies or is swapped while waiting: before, the script stopped or could not use that condition; now it judges with the new Servant. Configs with up to three conditions and files exported earlier otherwise behave exactly as before.

## Shuffle and recheck when the first judgement is not met

Select **Shuffle cards → When → Start condition not met on first turn** in the shared settings (the place and the name are unchanged). **Read command cards, then branch commands by condition** must be enabled for this to run.

1. On the **first judgement**, FGA recognizes the face cards and checks every condition. Without a command before the conditions, the first judgement is the first turn of battle; with one, it is the turn where that command ends, including a Next Turn or Next Wave at its end (or the next turn if a wave change skipped it).
2. If any condition is met, there is no shuffle and that condition's command starts. If several are met, the upper one wins.
3. If none is met, FGA returns to the skill screen and tries a single shuffle with Mystic Code skill 3.
4. With the shuffled cards every condition is checked again, and the met condition's command starts **from the beginning on the same turn**.
5. If the new cards are still short, FGA attacks with them and passes the turn. After that, conditions keep being checked without shuffling.

The shuffle itself is not added to the waiting turn count. It is tried at most once per battle, at the first judgement, and resets on the next run. After the command has started this option does not shuffle again.

You must equip a Mystic Code whose skill 3 shuffles cards. If the command before the conditions already used Mystic Code skill 3, it may be on cooldown and the shuffle may not happen. FGA does not check the Mystic Code. The same hand is read up to three times before and after the shuffle; if it is not read as five cards the third time, FGA stops without attacking or starting the command. Unreadable cards follow the rules in "Targets are frontline positions". After the shuffle the recheck keeps condition 1's priority.

This option is fixed to the first judgement, so the wave number selector is hidden. The existing **None**, **No effective cards**, and **No cards matching NP** are unchanged. The two older automatic conditions act after the command has started, at the command wave you specify. Selecting the new option in Basic mode does not use the start-condition shuffle.

## Stun on a skipped turn

Turning on **Stun on a skipped turn** makes FGA stun an enemy with Mystic Code **skill 2 (Gandr)** on the skipped turn you choose. The switch is shown and used only in **Read command cards, then branch commands by condition**, and is off by default.

1. **Skipped turn to stun on** (1-99, default 1) means "the Nth skipped turn", counting only turns passed with a normal attack after the first judgement (turns of the command before the conditions are not counted). With 1 it is used on the first skipped turn. With 2 it is used only when a second turn has to be skipped, so nothing happens if only one turn is skipped before the command starts. If maximum skipped turns is set to 1 or more, a value above it never fires (0 = unlimited sets no limit).
2. On that turn FGA returns from the card screen to the skill screen, uses Mystic Code skill 2, reopens the cards, and attacks with face cards from the new hand. Using the skill does not count as a separate waiting turn.
3. Tapping **Stun target** opens the same enemy target screen as the skill maker (3 enemies, 6 enemies, Raid); the chosen enemy is selected before the skill is used. **None** keeps the current target.
4. It is used once per run. If the command starts before the Nth skipped turn, it is not used. The next run, or a run restarted after a turn-limit retreat, counts again from the beginning.
5. Combined with **Start condition not met on first turn** shuffling, the shuffle happens only at the first judgement. With N = 1 the order is shuffle, recheck, then stun, and if the shuffled hand meets a condition no stun is used. With N of 2 or more the shuffle is unchanged and the stun happens on the Nth skipped turn.
6. If FGA cannot return to the skill screen, the script stops without using the skill or attacking.

FGA does not check the Mystic Code and **casts whatever skill 2 is**. Equip a Mystic Code whose skill 2 is Gandr (for example the Chaldea Combat Uniform). The skill's cooldown then applies, so a later `k` in your own command may still be on cooldown. In Basic mode it is never used even if the stored switch is on, and turning the switch or the mode off keeps the stored values.


## Selection rules

Card counts and per-color counts only include **the usable face cards of the condition's target Servant**. Cards of other Servants, unusable cards such as stunned ones, and NP cards are excluded. Existing card recognition results are used; no new screen recognition or taps are added.

All conditions are checked from the top on the recognition result of the same card screen, and the first met condition's command and card priority start. If both are met, only the upper condition starts.

| Condition A (first) | Condition B (second) | Behavior |
|---|---|---|
| Met | Not met | Start A's command and priority |
| Not met | Met | Start B's command and priority |
| Met | Met | Start only condition A |
| Not met | Not met | Attack normally, check again next turn |

**Once one is chosen it is fixed until the battle ends.** If condition A becomes met on a later turn after B started, it does not switch. The next run checks every condition again.

While waiting, scheduled skills, NP, Spam and the old automatic shuffle are held. Only the first-judgement shuffle option is an exception, in the order above. Waiting continues across waves. On the turn a condition is met, FGA returns to the skill screen and runs the selected command from its beginning.

## Shifting waves and turns

Example when a condition is met at **actual Wave 2, Turn 3**:

| Position in chosen command | Actual execution position |
|---|---|
| Wave 1, Turn 1 | Wave 2, Turn 3 |
| Wave 1, Turn 2 | Wave 2, Turn 4 |
| Wave 2, Turn 1 | Wave 3, Turn 1 |

The shared Spam and standard auto-shuffle wave settings follow the shifted command waves. The Card Priority and Brave Chains entries of the chosen setting follow "Card priority entries" above; without a command before the conditions they match the shifted command. The new shuffle option applies only at the first judgement. Actual turn statistics include waited turns. Because shifting does not add extra waves to the quest, later waves in the command may not be reached.


## Edge cases and exception handling

- The same Servant can be set in several conditions without an error; they are judged from the top.
- An empty target position counts as 0 cards. The script stops only when every condition's target position is empty and no condition is met.
- Unusable face cards such as stunned ones, unread cards and NP cards are not counted as the target's cards. No condition is left out of the judgement.
- If the face cards are not read as five cards, FGA reads up to three times in the same turn, and if that still fails it stops without any further attack. Go back from the card screen and run it again.
- If a wait limit is set and the condition is still not met after passing that many attacks, FGA stops. A hand that meets a condition after the last allowed wait can still start.
- If the battle ends before a condition is met, "command not executed" is recorded and reset for the next run. The same applies when it ends before the command before the conditions finishes.

## Tip: NP + 2 face cards

In each setting, include one NP for that condition's target, set the required card count to 2 or more, set **Cards before NP** to `0`, and set **Brave Chains** to **With NP**. Also check NP Spam in the shared **Spam mode** settings so extra NPs do not cut in.

Start conditions do not check whether the NP gauge is full or whether NP use is sealed. If a skill triggers a card shuffle, type change, or party swap, the actual hand may change and FGA selects from the updated hand. Commands never re-apply start conditions or repeat skills that have already been used.
