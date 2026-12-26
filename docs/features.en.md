# Added and modified features

[← README](../README.en.md) · [한국어](features.md) | [English](features.en.md) | [日本語](features.ja.md)

## Convenience features

| Feature | Summary |
|---|---|
| [In-app update](../wiki/scripts/Modified-Features-EN.md) | Downloads a new stable release inside the app and installs it after checking its SHA-256, package, version and signer (Android 9+). Automatic updates install only while FGA, scripts, log capture and the game are not in use. Settings are under Options → Advanced → Update settings. |
| [Walkthrough](../wiki/scripts/Event-Progress-EN.md) | Shows the mission order and run counts, or the point progress, of a running event. For roulettes it shows the current box, the items left and the total progress the held coins reach. It never operates the game. |
| [Home screen widgets](../wiki/scripts/Widgets-EN.md) | A service start/stop widget and a per-account AP widget, following the system theme by default. |
| [Battle config folders](../wiki/scripts/Battle-Config-Folders-EN.md) | Groups battle configs into folder boxes you can fold in the list and the launcher. |
| [FGA script management](../wiki/scripts/Script-Management-EN.md) | Imports battle config scripts and support images, and exports chosen scripts, on one screen. |
| [Import original FGA data](../wiki/scripts/Original-FGA-Import-EN.md) | Imports scripts and support images from the original FGA. |
| [Chaldea command import](../wiki/scripts/Chaldea-Import-EN.md) | Converts a Chaldea share link into script commands, splitting waves and turns by the quest's wave count.<br>The Kotlin implementation follows the conversion logic in [Unic31/fgo-converter](https://github.com/Unic31/fgo-converter) (commit `c4b6571`). |
| [Servant number images](../wiki/scripts/Servant-Number-Portraits-EN.md) | Creates and saves support images by number or name, also straight from the Preferred Servant / CE picker, where a long press deletes a saved image. |
| [Game area](../wiki/scripts/Game-Area-Preview-EN.md) | Previews the split-screen game area while adjusting it, with auto-fit from a screenshot. |
| [Added-features fine tune](../wiki/scripts/Added-Features-Fine-Tune-EN.md) | Adjusts waits and match similarity of the fork's features per area. |

## Auto Skill, farming and upgrades

| Feature | Summary |
|---|---|
| [Read command cards, then branch commands by condition](../wiki/scripts/Card-Count-Start-EN.md) | After a pre-condition command, checks card-count conditions (at least or at most, AND/OR) on the front-line positions 1-3 from the top and runs the command of the first one that matches. Any number of conditions, each with its own card priority. It can stun with Gandr on the Nth skipped turn. |
| [Card priority extensions](../wiki/scripts/Card-Priority-EN.md) | Up to 10 entries, wave or turn steps, and a Servant style, with the style and servant priority set per entry. Chain priority (Mighty and colour chains) and Aoko card change detection can be turned on. |
| [Fixed attack order](../wiki/scripts/Direct-Cards-EN.md) | Sets the order of cards and NPs for a turn. |
| [First-turn shuffle](../wiki/scripts/Modified-Features-EN.md#first-turn-shuffle) | Shuffles and rechecks when first-turn conditions are not met. |
| [Hakuno Shuffle](../wiki/scripts/Hakuno-Shuffle-EN.md) | Repeats an NP-cost first skill until the card condition is met. |
| [Enemy layout targets](../wiki/scripts/Enemy-Layout-Targets-EN.md) | Targets enemies in six-enemy and raid layouts. |
| [Fixed command spell tap](../wiki/scripts/Command-Spell-Tap-EN.md) | Taps the command spell button at a fixed position for each screen shape. |
| [Grand support CE](../wiki/scripts/Support-Grand-CE-EN.md) | Picks a Grand support by its CEs alone, with no preferred servant, and checks the normal and reward slot CEs and the bond CE effect of Grand supports. A required CE can be set. |
| [Support Append Skills](../wiki/scripts/Support-Append-Skills-EN.md) | Picks supports whose Append Skills are level 10. |
| [Support scores](../wiki/scripts/Support-Score-62-EN.md) | Picks Class +62 / Grand +16 supports, also without a preferred servant, and keeps a weakly read +62 or +16. |
| [Support NP level](../wiki/scripts/Support-NP-Level-EN.md) | Picks supports at or above a minimum NP level. |
| [Ascension select](../wiki/scripts/Ascension-Select-EN.md) | Tells ascensions apart by Servant name and NP image. |
| [Weekly mission clear](../wiki/scripts/Weekly-Mission-Route-EN.md) | Runs the chosen missions on the lowest-AP route, Treasure Vault Beginner included, and repeats it. |
| [Clear mission popups before Repeat](../wiki/scripts/Mission-Popup-Clear-EN.md) | Clears piled-up mission popups so they do not cover the wave and turn display. |
| [Teapots / Storm Pods](../wiki/scripts/Quest-Items-EN.md) | Sets ON/OFF before the quest starts. |
| [Turn-limit retreat](../wiki/scripts/Turn-Limit-Retreat-EN.md) | Retreats and restarts on a wipe or at turn N, and stops after a set number of retreats in a row. |
| [Bond tracking / MAX stop](../wiki/scripts/Bond-Tracking-EN.md) | Adds up bond gains and stops at MAX. |
| [Friend request after quest](../wiki/scripts/Modified-Features-EN.md#auto-friend-request) | Sends a friend request after using a non-friend support. |
| [CE auto-enhance](../wiki/scripts/CE-Auto-Enhance-EN.md) | Turns on auto-select with the recommended filter and repeats enhancement. |
| [Skill / Append Skill auto-upgrade](../wiki/scripts/Auto-Skill-Level-EN.md) | Upgrades each skill to its target level, cross-checking the panel and dialog levels. |
| [FP summon auto-sell](../wiki/scripts/FP-Auto-Sell-EN.md) | Sells unlocked cards when the Servant box is full, returns to the set banner position and continues summoning. |

## Log collection and account management

| Feature | Summary |
|---|---|
| [Log collection](../wiki/scripts/Gains-Tracker-EN.md) | Records each script run's gains and changes outside scripts from the game server's responses (Android 10+, KR and JP), with FGA VPN, an external proxy app or root as the connection mode. The engine calculates the account state and shows the reason when it is missing or stopped. |
| [Account dashboard](../wiki/scripts/Gains-Tracker-EN.md#account-dashboard) | Shows AP, currencies, Servants, items, formations, quest records, shop purchases and past events in sections from the account cards on Home. The Servant collection shows the bond level, the points within it (MAX at the cap) and per-class bond totals. Home also shows running events and recent changes. |
| [Battle log](../wiki/scripts/Battle-Log-EN.md) | Keeps up to 200 finished runs and outside-script changes per kind, filtered by date, source and resource, and viewable by game day. |
| [Friend manager](../wiki/scripts/Friend-Manager-EN.md) | Collects the Servants and CEs in your friends' formations, with filters. |
| [Support list filter](../wiki/scripts/Support-List-Filter-EN.md) | While log collection is on, leaves supports that do not meet your conditions (Servants with their ascension and costume, CEs, +62, Grand, Grand +16, Grand class bond total and more) out of the support list the game shows. |
| [Chaldea auto sync](../wiki/scripts/Chaldea-Sync-EN.md) | Writes collected account data into Chaldea through Shizuku or root. |

[← README](../README.en.md)
