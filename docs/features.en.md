# Added and modified features

[← README](../README.en.md) · [한국어](features.md) | [English](features.en.md) | [日本語](features.ja.md)

## Convenience features

| Feature | Summary |
|---|---|
| [In-app update](https://puruuun.github.io/FGA-Modified/en/scripts/Modified-Features-EN/#check-for-updates) | Downloads a new stable release inside the app and installs it after checking its SHA-256, package, version and signer (Android 9+). Automatic updates install only while FGA, scripts, log capture and the game are not in use. Settings are under Options → Advanced → Update settings. Check for updates on demand from update settings. |
| [Shizuku and root control](https://puruuun.github.io/FGA-Modified/en/scripts/Shizuku-EN/) | Check readiness on Home and use either mode for gestures and screenshots. Shizuku also supports pinch gestures on weekly mission maps. |
| [Walkthrough](https://puruuun.github.io/FGA-Modified/en/scripts/Event-Progress-EN/) | Shows the mission order and run counts, or the point progress, of a running event. For roulettes it shows the current box, the items left and the total progress the held coins reach. It never operates the game. |
| [Home screen widgets](https://puruuun.github.io/FGA-Modified/en/scripts/Widgets-EN/) | A service start/stop widget and a per-account AP widget, following the system theme by default. |
| [Battle config folders](https://puruuun.github.io/FGA-Modified/en/scripts/Battle-Config-Folders-EN/) | Groups battle configs into folder boxes you can fold in the list and the launcher. |
| [FGA data management](https://puruuun.github.io/FGA-Modified/en/scripts/Script-Management-EN/) | Import or export scripts and support images. Transfer saved account history separately when moving to another device. |
| [Import original FGA data](https://puruuun.github.io/FGA-Modified/en/scripts/Original-FGA-Import-EN/) | Imports scripts and support images from the original FGA. |
| [Chaldea command import](https://puruuun.github.io/FGA-Modified/en/scripts/Chaldea-Import-EN/) | Converts a Chaldea share link into script commands, splitting waves and turns by the quest's wave count.<br>The Kotlin implementation follows the conversion logic in [Unic31/fgo-converter](https://github.com/Unic31/fgo-converter) (commit `c4b6571`). |
| [Servant number images](https://puruuun.github.io/FGA-Modified/en/scripts/Servant-Number-Portraits-EN/) | Creates and saves support images by number or name, also straight from the Preferred Servant / CE picker, where a long press deletes a saved image. |
| [Game area](https://puruuun.github.io/FGA-Modified/en/scripts/Game-Area-Preview-EN/) | Previews the split-screen game area while adjusting it, with auto-fit from a screenshot. |
| [Added-features fine tune](https://puruuun.github.io/FGA-Modified/en/scripts/Added-Features-Fine-Tune-EN/) | Adjusts waits and match similarity of the fork's features per area. |

## Auto Skill, farming and upgrades

| Feature | Summary |
|---|---|
| [Read command cards, then branch commands by condition](https://puruuun.github.io/FGA-Modified/en/scripts/Card-Count-Start-EN/) | After a pre-condition command, checks card-count conditions (at least or at most, AND/OR) on the front-line positions 1-3 from the top and runs the command of the first one that matches. Any number of conditions, each with its own card priority. It can stun with Gandr on the Nth skipped turn. |
| [Card priority extensions](https://puruuun.github.io/FGA-Modified/en/scripts/Card-Priority-EN/) | Up to 10 entries, wave or turn steps, and a Servant style, with the style and servant priority set per entry. Chain priority (Mighty and colour chains) and Aoko card change detection can be turned on. |
| [Fixed attack order](https://puruuun.github.io/FGA-Modified/en/scripts/Direct-Cards-EN/) | Sets the order of cards and NPs for a turn. |
| [First-turn shuffle](https://puruuun.github.io/FGA-Modified/en/scripts/Modified-Features-EN/#first-turn-shuffle) | Shuffles and rechecks when first-turn conditions are not met. |
| [Hakuno Shuffle](https://puruuun.github.io/FGA-Modified/en/scripts/Hakuno-Shuffle-EN/) | Repeats an NP-cost first skill until the card condition is met. |
| [Enemy layout targets](https://puruuun.github.io/FGA-Modified/en/scripts/Enemy-Layout-Targets-EN/) | Targets enemies in six-enemy and raid layouts. |
| [Fixed command spell tap](https://puruuun.github.io/FGA-Modified/en/scripts/Command-Spell-Tap-EN/) | Taps the command spell button at a fixed position for each screen shape. |
| [Grand support CE](https://puruuun.github.io/FGA-Modified/en/scripts/Support-Grand-CE-EN/) | Picks a Grand support by its CEs alone, with no preferred servant, and checks the normal and reward slot CEs and the bond CE effect of Grand supports. A required CE can be set. |
| [Support Append Skills](https://puruuun.github.io/FGA-Modified/en/scripts/Support-Append-Skills-EN/) | Picks supports whose Append Skills are level 10. |
| [Support scores](https://puruuun.github.io/FGA-Modified/en/scripts/Support-Score-62-EN/) | Picks Class +62 / Grand +16 supports, also without a preferred servant, and keeps a weakly read +62 or +16. |
| [Support NP level](https://puruuun.github.io/FGA-Modified/en/scripts/Support-NP-Level-EN/) | Picks supports at or above a minimum NP level. |
| [Ascension select](https://puruuun.github.io/FGA-Modified/en/scripts/Ascension-Select-EN/) | Tells ascensions apart by Servant name and NP image. |
| [Weekly mission clear](https://puruuun.github.io/FGA-Modified/en/scripts/Weekly-Mission-Route-EN/) | Runs the chosen missions on the lowest-AP route, Treasure Vault Beginner included, and repeats it. |
| [Clear mission popups before Repeat](https://puruuun.github.io/FGA-Modified/en/scripts/Mission-Popup-Clear-EN/) | Clears piled-up mission popups so they do not cover the wave and turn display. |
| [Teapots / Storm Pods](https://puruuun.github.io/FGA-Modified/en/scripts/Quest-Items-EN/) | Sets ON/OFF before the quest starts. |
| [Turn-limit retreat](https://puruuun.github.io/FGA-Modified/en/scripts/Turn-Limit-Retreat-EN/) | Retreats and restarts on a wipe or at turn N, and stops after a set number of retreats in a row. |
| [Bond tracking / MAX stop](https://puruuun.github.io/FGA-Modified/en/scripts/Bond-Tracking-EN/) | Set bond gain tracking, MAX stop and ignored positions once per server in the launcher. They apply to all quests on that server. |
| [Friend request after quest](https://puruuun.github.io/FGA-Modified/en/scripts/Modified-Features-EN/#auto-friend-request) | Sends a friend request after using a non-friend support. |
| [CE auto-enhance](https://puruuun.github.io/FGA-Modified/en/scripts/CE-Auto-Enhance-EN/) | Turns on auto-select with the recommended filter and repeats enhancement. |
| [Skill / Append Skill auto-upgrade](https://puruuun.github.io/FGA-Modified/en/scripts/Auto-Skill-Level-EN/) | Upgrades each skill to its target level, cross-checking the panel and dialog levels. |
| [FP summon auto-sell](https://puruuun.github.io/FGA-Modified/en/scripts/FP-Auto-Sell-EN/) | Sells unlocked cards when the Servant box is full, returns to the set banner position and continues summoning. |

## Log collection and account management

| Feature | Summary |
|---|---|
| [Log collection](https://puruuun.github.io/FGA-Modified/en/scripts/Gains-Tracker-EN/) | Records each script run's gains and changes outside scripts from the game server's responses (Android 10+, KR and JP), with FGA VPN, an external proxy app or root as the connection mode. The engine calculates the account state and shows the reason when it is missing or stopped. |
| [Account dashboard](https://puruuun.github.io/FGA-Modified/en/scripts/Gains-Tracker-EN/#account-dashboard) | Shows AP, currencies, Servants, items, formations, quest records, shop purchases and past events in sections from the account cards on Home. The Servant collection shows the bond level, the points within it (MAX at the cap) and per-class bond totals. Home also shows running events and recent changes. |
| [Account growth history](https://puruuun.github.io/FGA-Modified/en/scripts/Account-Archive-EN/) | Compare changes in currencies, items and bond on one chart over a selected period. |
| [Battle log](https://puruuun.github.io/FGA-Modified/en/scripts/Battle-Log-EN/) | Keeps up to 200 finished runs and outside-script changes per kind, filtered by date, source and resource, and viewable by game day. |
| [Friend manager](https://puruuun.github.io/FGA-Modified/en/scripts/Friend-Manager-EN/) | View full normal, event and Grand lineups. Find friends with fewer than six distinct normal and event decks or missing class slots. |
| [Support list filter](https://puruuun.github.io/FGA-Modified/en/scripts/Support-List-Filter-EN/) | While log collection is on, leaves supports that do not meet your conditions (Servants with their ascension and costume, CEs, +62, Grand, Grand +16, Grand class bond total and more) out of the support list the game shows. The filter follows the selected script or its linked profile. KR and JP use separate settings. |
| [Chaldea auto sync](https://puruuun.github.io/FGA-Modified/en/scripts/Chaldea-Sync-EN/) | Writes collected account data into Chaldea through Shizuku or root. |

[← README](../README.en.md)
