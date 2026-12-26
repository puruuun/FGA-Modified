[← README](../../README.en.md)

# Auto Skill, farming and upgrades

[한국어](automation.md) | [English](automation.en.md) | [日本語](automation.ja.md)

Choose commands based on the cards dealt, select supports and set conditions for ending a run.

[Commands and cards](#commands-and-cards) · [Support selection](#support-selection) · [Farming and stop conditions](#farming-and-stop-conditions) · [Summoning and upgrades](#summoning-and-upgrades)

## Commands and cards

| Feature | Summary |
|---|---|
| [Read command cards, then branch commands by condition](../../wiki/scripts/Card-Count-Start-EN.md) | After a pre-condition command, checks card-count conditions (at least or at most, AND/OR) on the front-line positions 1-3 from the top and runs the command of the first one that matches. Any number of conditions, each with its own card priority. It can stun with Gandr on the Nth skipped turn. |
| [Card priority extensions](../../wiki/scripts/Card-Priority-EN.md) | Up to 10 entries, wave or turn steps, and a Servant style, with the style and servant priority set per entry. Chain priority (Mighty and colour chains) and Aoko card change detection can be turned on. |
| [Fixed attack order](../../wiki/scripts/Direct-Cards-EN.md) | Sets the order of cards and NPs for a turn. |
| [First-turn shuffle](../../wiki/scripts/Modified-Features-EN.md#first-turn-shuffle) | Shuffles and rechecks when first-turn conditions are not met. |
| [Hakuno Shuffle](../../wiki/scripts/Hakuno-Shuffle-EN.md) | Repeats an NP-cost first skill until the card condition is met. |
| [Enemy layout targets](../../wiki/scripts/Enemy-Layout-Targets-EN.md) | Targets enemies in six-enemy and raid layouts. |
| [Fixed command spell tap](../../wiki/scripts/Command-Spell-Tap-EN.md) | Taps the command spell button at a fixed position for each screen shape. |

## Support selection

| Feature | Summary |
|---|---|
| [Grand support CE](../../wiki/scripts/Support-Grand-CE-EN.md) | Picks a Grand support by its CEs alone, with no preferred servant, and checks the normal and reward slot CEs and the bond CE effect of Grand supports. A required CE can be set. |
| [Support Append Skills](../../wiki/scripts/Support-Append-Skills-EN.md) | Picks supports whose Append Skills are level 10. |
| [Support scores](../../wiki/scripts/Support-Score-62-EN.md) | Picks Class +62 / Grand +16 supports, also without a preferred servant, and keeps a weakly read +62 or +16. |
| [Support NP level](../../wiki/scripts/Support-NP-Level-EN.md) | Picks supports at or above a minimum NP level. |
| [Ascension select](../../wiki/scripts/Ascension-Select-EN.md) | Tells ascensions apart by Servant name and NP image. |

## Farming and stop conditions

| Feature | Summary |
|---|---|
| [Weekly mission clear](../../wiki/scripts/Weekly-Mission-Route-EN.md) | Runs the chosen missions on the lowest-AP route, Treasure Vault Beginner included, and repeats it. |
| [Clear mission popups before Repeat](../../wiki/scripts/Mission-Popup-Clear-EN.md) | Clears piled-up mission popups so they do not cover the wave and turn display. |
| [Teapots / Storm Pods](../../wiki/scripts/Quest-Items-EN.md) | Sets ON/OFF before the quest starts. |
| [Turn-limit retreat](../../wiki/scripts/Turn-Limit-Retreat-EN.md) | Retreats and restarts on a wipe or at turn N, and stops after a set number of retreats in a row. |
| [Bond tracking / MAX stop](../../wiki/scripts/Bond-Tracking-EN.md) | Adds up bond gains and stops at MAX. |
| [Friend request after quest](../../wiki/scripts/Modified-Features-EN.md#auto-friend-request) | Sends a friend request after using a non-friend support. |

## Summoning and upgrades

| Feature | Summary |
|---|---|
| [CE auto-enhance](../../wiki/scripts/CE-Auto-Enhance-EN.md) | Turns on auto-select with the recommended filter and repeats enhancement. |
| [Skill / Append Skill auto-upgrade](../../wiki/scripts/Auto-Skill-Level-EN.md) | Upgrades each skill to its target level, cross-checking the panel and dialog levels. |
| [FP summon auto-sell](../../wiki/scripts/FP-Auto-Sell-EN.md) | Sells unlocked cards when the Servant box is full, returns to the set banner position and continues summoning. |

---

[← README](../../README.en.md) · [Log collection and account management](logs.en.md) · [Convenience features](tools.en.md)
