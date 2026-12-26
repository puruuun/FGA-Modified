# FGA(mod) Detailed Guide

If you are new here, start with [Installation Guide](Installation-EN.md) and [Log Collection Setup](Log-Collection-Setup-EN.md).

**Testing is limited to the KR (Korean) and JP (Japanese) servers. Behavior on other servers has not been verified.**

Check each feature's dedicated page for detailed settings. This page provides an overall overview.

## Game Area

Under **Options → Advanced → Game area (experimental)**, you can adjust custom offsets while previewing the red configured area and green actual recognition area. In split screen, align the green border with the edges of the game image. [Details](Game-Area-Preview-EN.md)

## Hakuno Shuffle

Repeats the NP-consuming first skill until the card condition is met, with configurable min/max presses and stop-on-unmet options. Turn off the in-game skill use confirmation. [Details](Hakuno-Shuffle-EN.md)

## CE Auto-Enhance

Turns on auto-select using the game's recommended-selection filters on JP and KR and repeats enhancement. [Details](CE-Auto-Enhance-EN.md)

## Battle Start Conditions

<a id="card-start"></a>

### Command Start Based on Face-Card Count

Enable **Command card count mode** and choose a target Servant from frontline slots 1–3 along with the required face-card count (1–5). Once the hand contains **at least** the configured number of usable cards, the reserved command starts from the beginning. Unusable cards (such as stunned cards) are excluded.

If the condition is not met, skills and NPs are held and the turn advances with normal attacks before rechecking next turn. You can also set a maximum number of skipped turns (0 means unlimited). Turning the toggle off restores the original behavior while keeping your settings. An option can also stun an enemy with Mystic Code skill 2 (Gandr) on the Nth skipped turn you choose. [Details](Card-Count-Start-EN.md)

<a id="turn-limit-retreat"></a>

### Retreat and Restart

Retreats and restarts the quest when the party is wiped out (all servers), and when N is 1 or higher, also retreats upon reaching turn N (KR/JP). Retreats do not count as runs, and you can stop after 3 retreats in a row. Replaces the previous "Enable withdraw" toggle. [Details](Turn-Limit-Retreat-EN.md)

<a id="dual-conditions"></a>

### Two Servant Conditions

You can add a second target Servant and required card count. Both conditions are evaluated against the same hand.

| First condition | Second condition | Execution |
|---|---|---|
| Met | Not met | Setting 1 |
| Not met | Met | Setting 2 |
| Met | Met | Setting 1 takes precedence |
| Not met | Not met | Normal attack and recheck next turn |

Once a setting is chosen, it stays active until that battle ends; the next run rechecks conditions from scratch. Set the second target to **Not used** for single-condition mode. Selecting the same Servant for both conditions prevents starting.

When the second condition is active, you can also add a third condition (checked in `1 → 2 → 3` order, starting the first setting met). The third condition has its own command and card priorities; see [Servant Condition Mode](Card-Count-Start-EN.md) for full details.

<a id="separate-settings"></a>

### Per-Condition Command and Card Settings

Each enabled start condition stores its own **Command, Card Priority, Use Servant Priority, Brave Chains, and Rearrange Cards**. Default and Setting 1 share the same values, and copy, export, and import include all condition settings.

<a id="command-timing"></a>

### Shifting Command Position by Skipped Turns

The point where the condition is met is treated as command wave 1, turn 1. For instance, if commands start at actual wave 2, turn 3, command wave 1, turn 2 executes at actual wave 2, turn 4. Once started, start conditions are not checked again.

<a id="shared-automatic-use"></a>

### Shared Spam Mode and Card Shuffle

**Automatic skill/NP use (Spam mode)**, **Shuffle cards**, Party, Server, Support, and Auto choose target are managed in one shared place rather than split per condition.

<a id="first-turn-shuffle"></a>

### Shuffle When First-Turn Start Condition Is Unmet

Choosing **Shuffle cards → When → Start condition not met on first turn** uses the third Master Skill once on wave 1, turn 1 if conditions are unmet, then rechecks the new hand. If satisfied, commands start on the same turn; otherwise, the turn proceeds with normal attacks and waits for the next turn. This shuffle happens at most once on the first turn of battle and is not counted toward skipped turns.

Used only in card-count mode and requires a Mystic Code whose third skill shuffles cards. If card recognition is unclear, the same hand is checked up to three times before stopping without attacking.

## Support Selection

<a id="auto-friend-request"></a>

### Send Friend Request After Quest

Only the setting title is shown in the UI.

Enabling **Support → Preferred → Friend → Send friend request after quest** in a battle config sends a friend request instead of declining after using a non-friend support. Saved per battle config and off by default. Works in **Preferred** mode, including supports picked via fallback First or Manual selection. Enabling **Friends Only** turns off and disables this option.

If the other player's friend list is full and the request prompt remains on screen, FGA checks again 1 second later and declines.

### Downloading Preferred Servant / CE Images

**Download images** at the bottom-left of the **Preferred Servants / Preferred CEs** pickers under **Battle Configs → \<config\> → Support** opens the search-and-save dialog directly. Newly saved folders are automatically added to your checked selection while keeping existing checks. Tap **OK** to save into the config; downloaded images remain even if you tap **Cancel**. [Details](Servant-Number-Portraits-EN.md)

**Reset** at the right of the picker's title row clears every tick. Tap **OK** to apply it to the config; **Cancel** keeps the previous selection. It is hidden in delete mode.

<a id="support-append"></a>

### Support Append Skills

Enable **Support → Preferred → Preferred Servants → Check Append Skills** and set Append slots 1–5 to `10 / x`. Only supports where every slot set to `10` is level 10 qualify; locked slots do not count as 10. [Details](Support-Append-Skills-EN.md)

<a id="support-score"></a>

### Support Score (Class +62 / Grand +16)

Toggle **Require Class score +62** and **Require Grand score +16** independently under **Support → Preferred → Preferred Servants**. Every enabled condition must pass. [Details](Support-Score-62-EN.md)

<a id="support-np"></a>

### Support NP Level

Enable **Support → Preferred → Preferred Servants → Check support NP level** and choose a **Minimum NP level** (1–5). Only supports at or above that NP level are selected. [Details](Support-NP-Level-EN.md)

Check order is: Servant → ordinary conditions / scores / NP level → Append Skills → selection. If an earlier check fails, FGA skips switching the display to inspect Append Skills.

### Re-Ascension Distinction

Distinguishes different ascensions of the same Servant using Servant-name + NP-name images created with Support Image Maker. [Details](Ascension-Select-EN.md)

## During Battle

<a id="direct-cards"></a>

### Direct Cards (Fixed Attack Order)

Under **Command → Attack → Direct cards** (next to **Cards before NP**), specify the exact order of three face cards and NPs. On a turn using direct cards, Brave Chain selection, Rearrange Cards, and added NP Spam do not apply.

If a required card is missing, the script stops before tapping. Selecting **Unselected** for a slot or checking **Fill missing and unselected cards by priority** fills empty face-card slots using card priority (checked automatically when any slot is Unselected). [Details](Direct-Cards-EN.md)

<a id="quest-items"></a>

### Automatic Teapot / Storm Pod ON/OFF

Turning on **Options → Battle → Enable Teapot/Storm Pod control** sets Storm Pods and Teapots ON or OFF before Quest Start to match the **Use Storm Pods / Use Teapots** checkboxes in the Battle launcher. Choices are remembered per server. [Details](Quest-Items-EN.md)

<a id="bond-tracking"></a>

### Bond Point Tracking & MAX Stop

Configured under **Battle launcher → Bond points**. Sums bond gains for result characters 1–5 to show on the exit screen, and stops at that quest's result screen if any unignored character hits MAX. You can check **Ignore MAX for checked characters**. [Details](Bond-Tracking-EN.md)

<a id="command-spell-tap"></a>

### Fixed Command Spell Button Tap

When using a Command Spell in battle, instead of template-matching the `"Command Spell"` text, FGA taps the fixed coordinates of the Command Spell diamond to the left of the Master portrait for 16:9 and wide screens. Subsequent steps behave as before, and if no confirmation dialog appears, FGA treats Command Spells as depleted and stops the battle. [Details](Command-Spell-Tap-EN.md)

### Master Skill Menu Delay

When a master skill (or Order Change) is used, the wait after pressing the Master Skill button, before the menu is used, can be changed under **Fine tune → Wait → Master Skill Menu Delay**. The range is 300–3000ms in 100ms steps, and the default is 1500ms, which behaves exactly as before. Setting it too low can make master skills fail on slow devices. The **Wait Multiplier** setting also scales this wait, as it did for the fixed 1.5 s; for example, 300 ms at 50% waits 150 ms.

## Other Features

App language selection moved to **Options → Advanced → App Language**. The app applies the chosen language itself, so script messages, notifications and toasts follow it. System dialogs (permission and screen capture prompts) follow the system language. Under **Options → Advanced → Dark mode**, you can pick **Follow system** (default), **Light**, or **Dark**, taking effect immediately across the app. In-battle overlays always stay dark, and the AP widget follows Widget settings.

View and delete finished battle records and outside-script changes in the **Log** tab (supports 50 / 100 / 200 entry retention and filters by date, profile, source, and resource gains). [Details](Battle-Log-EN.md)

<a id="chaldea-import"></a>

### Chaldea Command Import

Paste a Chaldea share URL into **Import from link** on the Command line and tap **Convert and apply** to convert battle actions into commands. Existing commands are replaced only when conversion succeeds. Check **Ignore enemy targeting information** to omit enemy-target commands. [Details](Chaldea-Import-EN.md)

<a id="original-fga-import"></a>

### Import Original FGA Data

Import scripts, support images, or both from the original FGA under **Tools**. [Details](Original-FGA-Import-EN.md)

### Log Collection · Friend Manager · Additional Tools

[Log Collection Setup](Log-Collection-Setup-EN.md) · [Log Collection](Gains-Tracker-EN.md) · [Friend Manager](Friend-Manager-EN.md) · [FP Auto-Sell](FP-Auto-Sell-EN.md) · [Auto Skill / Append Level](Auto-Skill-Level-EN.md) · [Weekly Mission Clear](Weekly-Mission-Route-EN.md) · [Servant Number Images](Servant-Number-Portraits-EN.md)

### Check for Updates

The installed version appears at the top of **Options → Advanced → Update settings**. Tap **Check for updates now** even if **Check for updates** is off. Stable builds check stable releases and beta builds check beta releases.

- A newer release opens the update dialog, even if you chose **Later** or **Skip this version**. Checking manually preserves those choices for automatic checks.
- If you have the latest version, the row says so. If the check fails, the row distinguishes a network problem from a GitHub request limit.
- The row is disabled while checking. Tap again within a minute to see the previous manual result. During a download or installation, tapping only reopens the progress dialog.

With **Check for updates** on, the app checks when you open it and once a day in the background. Automatic checks use the saved result until an hour has passed since the last request to GitHub. No phone notifications are sent.

When a newer version exists, a dialog opens. It does not open while a script is running or starting, or while Chaldea sync is reading or writing Chaldea's data; it opens the next time the app screen opens after that ends. If a script starts while the dialog is open, nothing is installed and the dialog closes quietly. It opens as usual when only the overlay service is on with no script running, and while log capture is on.

- **Update now**: downloads the APK, checks it and installs it. It downloads on unmetered networks (Wi-Fi and the like) only. On mobile data with **Download updates on mobile data** off, it does not download and shows a one-line note instead.
- **Open release**: opens the GitHub release page.
- **Later**: hides that version for 24 hours.
- **Skip this version**: hides that version for good and does not update to it automatically. A file already downloaded for it is deleted.

FGA closes while it installs, and the overlay service and the screen-capture permission end as when the app is closed. FGA does not open again by itself after the install; open FGA again. Once the install has started, scripts cannot be started.

Before installing, the downloaded APK must match the SHA-256 value GitHub reports, the package name, a higher version code and the signing key of the installed app. If any check fails, the file is deleted and only **Open release** remains. The app cache holds at most one update file, deleted after installing or on failure.

**Update automatically** (Options → Advanced → Update settings, on by default):

- New versions download on unmetered networks (Wi-Fi and the like) only. Turn on **Download updates on mobile data** (off by default) to allow mobile data for both Update now and automatic updates. An update is about 130 MB.
- Installs only while FGA is not open, no script is running, no Chaldea sync job is working, log capture is off (and is neither starting nor cleaning up its root rules) and the game is not being played. While FGA is in use (the Skill Maker included) it only downloads and checks; it installs once you go to the home screen or another app. While the Skill Maker (the command editor) is open, automatic updates do not install until you close it, even if you go to the home screen or the screen turns off, so unsaved edits are not lost. After an FGO screen appears, the game counts as played until FGA's main screen or the Skill Maker opens, also when you open the notification shade or an FGA overlay or switch to another app. While the screen is off, the game does not count as played. Right after FGA restarts, the game also counts as played until FGA's main screen or the Skill Maker opens. Without the accessibility service, installs only while the screen is off. Until then it waits and installs once the conditions hold.
- Android 12 and later install without asking. Android 9 to 11 install through the system confirmation the next time the dialog opens and **Update now** is tapped.
- If the system asks for a confirmation and you cancel it, that version is neither shown nor installed automatically for 24 hours.
- When a newer release comes out, the file of an older version that was waiting to install is deleted.
- Turning **Check for updates** off deletes a downloaded file. Turning only **Update automatically** off keeps it for **Update now** and stops automatic installs.
- If **Install unknown apps** is not allowed, the dialog explains it once and opens the settings screen. Automatic updates cannot install until it is allowed.
- If you installed through Obtainium, on Android 14 and later the first in-app update shows one Android confirmation saying the app usually gets updates from Obtainium. Tap Update; after that, automatic updates work as usual. To keep updating only with Obtainium, turn off **Check for updates**. Turning off only **Update automatically** still shows the dialog.

On Android 7 and 8 the app does not install updates itself; only **Open release** is offered.

### Two-Column Battle Config Layout

When the screen width is 600 dp or wider (tablets, landscape mode, BlueStacks), the Battle Config edit screen automatically uses a two-column layout: Name, Command, and summary cards on the left; Support, Command start, and Shuffle cards on the right. Narrower screens keep the single-column layout. There is no toggle; only screen layout changes while automation behavior and saved settings remain identical.

When the window is wider than 1280 dp, content width on Home, Battle Configs, Card Priority, Tools, Options, Weekly route settings, License, Fine-tune, Added features fine tune, Preferred Support, and Spam screens is capped at 1280 dp and centered automatically without any setting.

### Wide Screens (21:9, 2560×1080)

Edge button positions were adjusted so FGA works on wide screens such as BlueStacks `1680×720` and `2560×1080`. Screens wider than 21:9 compute coordinates as 21:9 just like the original FGA. Small digits (`+62/+16`, etc.) may fail to read at low or blurry resolutions; unreadable supports are treated as unmet and skipped.

### Post-Battle Close Prompt

When a centered bottom **Close** button appears after battle—such as `"Unlocked!"` notifications on Rank Up Quests—FGA closes it and returns to the quest list to continue. When Storm Pods run out, FGA detects the insufficient-consumables prompt and stops.

### Command code reward screen

On KR and JP, FGA closes the **reward screen** that shows a command code card full screen after a quest ("Please Tap the Screen"). It taps the centre of the screen, then closes the command code detail screen that opens next with **Close**, and continues. This screen does not count as a CE GET, so **Stop on CE GET** does not stop the run and no "CE GET!" notification is sent. When a CE appears in the same result flow, it is handled as a CE as before. Other servers behave as before.

<a id="mission-popup-clear"></a>

### Clear Mission Popups Before Repeat

Enabling **Tools → Clear mission popups before Repeat** rapidly taps the top center of the Repeat dialog for a set duration (1–60 s, default 10 s) before pressing Repeat to dismiss stacked mission popups. [Details](Mission-Popup-Clear-EN.md)

### Re-Acquiring Screen Capture After Screen Off

Turning the screen off makes Android end screen capture. Tapping Play afterward opens the screen-capture permission prompt again and starts immediately once allowed (without restarting the service); canceling does not start. If the screen turns off while a script is running, the script pauses and stops when resumed because capture was lost—simply tap Play again. Not applicable to root screenshots.

### Weekly Mission Route Settings

Turning off **Options → Battle → Use weekly mission automation** hides the button in the launcher (on by default). Missions appear in their original order without checkboxes on manual missions, while unchecked missions stay grayed out. Empty routes do not execute. Treasure Vault runs last via `Main → Chaldea Gate → Daily Quest list`, verified by the left-hand button and list contents. [Details](Weekly-Mission-Route-EN.md)

### Tabs, Home, Tools, Options and the Account Dashboard

The app has five tabs: **Home · Battle Configs · Log · Tools · Options**. Below 600 dp wide they sit in a bottom bar, from 600 dp in a rail on the left; sub-screens such as the account dashboard hide them. The selected tab stays selected when the screen rotates.

**Home** shows the app name with the build badge and the control mode status to its right (on a narrow phone the badge and status sit on a line under the name). With log-collection accounts, the account card row follows. The **Start log collection** and **Start Service** buttons float at the bottom right of Home; the list scrolls far enough that the buttons never cover its end, and the buttons work exactly as before. The old Home menu for Battle Configs, Log and More options has moved to the tabs.

The Home chip uses a neutral color when the selected control mode is ready and red when unavailable. Tap **Accessibility service: Disabled** to open Android accessibility settings. Tap **Accessibility service: Enabled** to disable it while the overlay is stopped. Tap **Shizuku mode: Unavailable** or **Root mode: No permission** to recheck the connection or permission. The ready **Shizuku mode** and **Root mode** chips have no tap action.

Below the account cards the blocks are **Running events**, **Recent runs**, **Most run scripts** and **Recent changes**, in that order. Every block title uses the same style and the blocks have the same spacing. When the Home content is 840 dp wide or more (for example a tablet in landscape) the blocks go into two columns: Running events (one box per server, stacked), Recent runs and Most run scripts stacked on the left and Recent changes on the right; the two columns are independent, so a tall block on one side leaves no gap on the other, and when one side has no block the other side spans the full width. Below 840 dp (phones, tablets in portrait) there is one column. **Recent changes** shows only when there is a log-collection account. With two or more accounts you pick one with the account chips, and their values are never merged. It shows the current value and the change for the chosen items (by default Saint Quartz, quartz fragments, summon tickets, QP and the four apples) and the servants (owned, ★5 NP total, all NP total, total bond level: the sum of the bond levels of all owned servants). Items are cells with the in-game icon and, left-aligned right after it, the count and the change mark; four cells per row when the cell area is 400 dp wide or more, otherwise two (left to right, top to bottom). Current values come from the latest captured account state, so a newly chosen item shows at once (the name shows instead when the icon cannot be loaded), and a long press shows the item name. QP and values of 100,000,000 or more are shortened, for example `2.13B` or `12.3M`. A green ▲ is a rise, a red ▼ a fall and "–" no change. When fewer days than the period are recorded the change is counted from the oldest record, and when recording has only just started and there is no earlier day to compare with, only the current values show and every change is "–". Choose the period (1 day, 7 days by default, or 30 days) in **Options → Advanced → Home screen settings**, and pick the items from the dashboard item list under **Recent changes items** (new picks are appended; **Reset to default** restores the default). A newly picked item shows its change once records have built up. Under each config name, **Recent runs** shows the date and the exit reason, then the run result (runs · average turns · time taken, plus the number of apples when any were used). The exit reason of a run the user stopped is not shown. **Running events server** chooses KR, JP or both (KR by default). Each running event takes three lines: its name, the time left, and the progress. The period line and the server label are not shown on event rows (the server appears only on "No running event · KR" lines). When a log-collection account has a record for it, the points and a progress bar show on the third line; with no record, the line is left out. For a roulette event whose log-collection account has a box record, the same **Total progress: box 2, 83 / 300** that the walkthrough's roulette card shows appears below the points line (if any); with no box record the line is left out. With two accounts the most recently updated one that has the record is shown with its name. The line is worked out only while the home screen is visible, from the stored account data and the event information; no new account data is downloaded.

The **Tools** tab lists **Walkthrough → Search and save support images → Import original FGA data → Export account data to Chaldea → Log collection → Friend manager → Support list filter → Clear mission popups before Repeat**, each shown under the same conditions as before. The **Options** tab is the former **More options**. The **Additional features** group is gone, and **Game area (experimental)** has moved to the top of the **Advanced** tab.

At the top of the **Advanced** tab is **Game area (experimental)**, followed by **Update settings** and beta-only **Save support score diagnostics**, with **Home screen settings** just above License. At the bottom of the **Battle** tab are **Use weekly mission automation**, **Enable bond tracking**, **Enable Teapot/Storm Pod control**, and, last, **Weekly quest tracking settings**.

Tapping **Options → Advanced → Disable battery optimization** (directly below Auto-start service) opens the system battery optimization list; select FGA and set it to **Not optimized / Unrestricted**.

Tapping an account card on the main screen opens that account's read-only dashboard showing **Profile, Resources and AP, Storage, Servant collection (sortable by Bond, Cost, Lv), Item inventory, Present box, Support formation, Grand formation, Mystic codes, Command code collection, Class score, Summon history, Quest records (clear counts), Shop (purchases and prism estimates), and Recent activity** (hiding missing sections). Wide screens display summary and list cards in two independent columns. The export icon left of Settings creates a Chaldea file for the current account, displays the saved filename and import instructions, and can be dismissed with **OK** or launch Chaldea directly via **Open Chaldea** if installed. [Details](Gains-Tracker-EN.md)

<a id="installation"></a>

## Installation and Updates

- **[Latest stable APK](https://github.com/puruuun/FGA-Modified/releases/latest)**: Supports Android 7+ ARM devices (`arm64-v8a` / `armeabi-v7a`).
- **Obtainium**: Add `https://github.com/puruuun/FGA-Modified` (GitHub) as the source or import [obtainium.json](../../obtainium.json). Keep prereleases turned off.
- Do not install APKs downloaded from anywhere other than GitHub Releases and Obtainium.

The app is named **FGA(mod)** with package `io.github.fate_grand_automata.cardcount`. It installs separately from the official FGA and can update in place over earlier modified builds. See [Installation Guide](Installation-EN.md) for installation and beta builds, [Log Collection Setup](Log-Collection-Setup-EN.md) for initial log-collection setup, and [Import Original FGA Data](Original-FGA-Import-EN.md) for importing `.fga` configs from the official app.

The full MIT License text is viewable in **Options → Advanced → License**. **Open-source notices** on the same screen shows the licences and copyright notices of the libraries and data files the app contains (OpenCV and others).

## Home-Screen Widgets

You can add a 1×1 widget to start/stop the FGA service and an Account info widget showing AP for captured accounts on your home screen. [Details](Widgets-EN.md)

## Root Control Mode

Turning on **Options → Advanced → Use root for control and screenshots** (default off) lets rooted devices and emulators run taps, screenshots (with `screencap` fallback when mirroring is unavailable), screen recording, and foreground server auto-detect through a `RootService`, without the Shizuku app, Accessibility Service, or screen capture consent. It is mutually exclusive with **Use Shizuku** (turning one on turns the other off), changes no system settings, and unbinds and releases every mirror when the service stops. [Shizuku guide](Shizuku-EN.md)
