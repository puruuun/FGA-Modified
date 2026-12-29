# Event Walkthrough

**Calculates which quests to run and how many times for a running event, from start to end. It does not operate the game; it only shows lists.** Pick a running event in **Tools → Walkthrough**, and a mission-type event shows this walkthrough. Points and roulette events are covered in [Walkthrough](Event-Progress-EN.md).

<div class="manual-example guide-tall" markdown="1">

[![Event Walkthrough · Example](../img/guide/mission-EN.png){ width="320" }](../img/guide/mission-EN.png)

<div markdown="1">

**How it works**

<ol class="guide-flow"><li>Event and account</li><li>Remaining missions</li><li>Calculate quests and runs</li><li>Recalculate as progress changes</li></ol>

The walkthrough suggests a route. It does not start quests.

</div>

</div>

With log-collection accounts on KR or JP, chips at the top pick the account (the first one at first), and the walkthrough uses its progress. Without an account, or when log collection is unavailable, the server follows the app language (Korean picks KR, any other language JP) and the walkthrough is calculated without progress. The account dashboard no longer has a Walkthrough tab or an event line in its Overview.

## What it shows

Two selectors sit at the top, and your choice is saved.

- **Mode**: `90++ first | Stepwise`
  - **90++ first**: goes through the open quests in efficiency order (recommended level 90++, 90+, 90, then by number, then larger bond, then smaller AP) and runs each until the mission it helps most is done. This is the default.
  - **Stepwise**: the combination with the fewest total runs that completes the target missions (AppMedia style).
- **View** (KR only): `Full chart | Current step`. JP shows only the current step because future data is not available.

On a wide pane (600 dp or more) the missions are on the left and the chart or current step on the right. The columns scroll on their own only with one event on a pane at least 480 dp tall; otherwise (several events, or a short pane such as a phone held sideways) the whole section scrolls, including the title, selectors, notices and event header. The left column is a **Missions** card; the right column is the **Walkthrough**, drawn as a vertical timeline. On a narrow pane (a phone) there is one column with two tabs on top, **Walkthrough | Missions n/m**. The Walkthrough tab is open first, and the chosen tab is remembered.

### Full chart (KR)

A timeline from the start of the event to the end, with numbered dots joined by a vertical line. Every account gets the same chart; steps the account has already passed show a check in the dot and are dimmed, and the first step not passed sits in a highlighted box marked **Now** and scrolled into view on first show.

- Story clear steps: the story and extra quests to clear.
- Each new free quest once: clear each newly opened free quest one time.
- Free quest steps: the quests and run counts for the missions that gate the next story, in efficiency order.
- Opening time steps: waiting for a quest or story that opens on a date.
- After the story: quests and counts that finish all remaining missions, then an EX step with the quest to farm and the high difficulty quest.
- Notes: party needed, training missions open, check yourself, and **Check the unlock condition** for quests whose release condition the app cannot judge.
- The EX step also names the missions that open the high difficulty quest ("Mission N" when a name is missing).
- Raid quests (quests with the raid flag) are neither free quests nor high difficulty quests, so they are left out of the calculation; the EX step only says how many were left out. A single bonus scenario that opens after the final epilogue is shown as an extra quest after the story, not as the last chapter. Without account data, a "not cleared" condition on a quest outside the event counts as open and gets no mark.
- If the calculation cannot continue, the step says where it stopped, for example "Calculation stopped here: before the quest, missions left: ...", and the chart stops. With too many quests a notice replaces the full chart.

### Current step (KR and JP)

Starts from the account progress and the current time and shows only up to the next story.

- **Next story**: the story to clear now, the quests and counts for the missions that gate the next story, or the opening time if only a date blocks it.
- **Remaining missions**: the quests and counts for the remaining open missions afterwards (higher efficiency on top, 90++ first).
- When the story is finished it shows the **After the story** result and EX.
- A free quest whose release condition the app cannot judge, used while the account has not cleared it, is marked **Check the unlock condition**. Check in the game that the quest is open. When the event's shared release-condition files are downloaded, the app judges them itself, so free quests that open and close with story sections and the encore (as in the Lilim Harlot rerun) get no mark. If a file could not be downloaded, or the condition is one the app does not know, the mark stays.

### Missions card

The Missions card has a header (**Missions** and `n / m done`), then one white card per mission with a small badge on the right, and two collapsed groups at the bottom. The number of completed missions and the time of the account data (`n minutes ago`) are in the event header above the columns, and the small **Recalculate** button is at the top of the tab.

- **Missions in progress**: the missions the calculation uses, with a `Progress a/b` badge. A line says so when there are none.
- **Check by hand** (`Check manually` badge): first the missions that need a party condition, as `Party with Setanta · 3 / 10`. A servant whose name is not found shows as "Servant #id", and only a class without a known name as "Class #id"; several are joined with " / ". Below them, the missions that are not calculated, such as drop collection, with the remaining count.
- **Cleared missions** (collapsed): the missions this account has already finished.
- **Waiting** (collapsed): missions with an opening time, a mission to achieve first, or a quest to clear first.

With no ongoing event, the selectors and the Recalculate button are hidden and the section shows a character picture with "No event is running." If loading failed, the notice stays and so does the Recalculate button.

- Under the right-hand list: **Locked quests** and **Quests without enemy data**.

## Automatic recalculation

When a battle result reaches the account data (the last update time changes), the walkthrough recalculates while its screen is open. **Recalculate** downloads the event and war data again.

## Requirements

- **Log collection**: mission progress and quest clears are read from the collected account data. Without it the progress is not counted and a notice says so. See [Gains Tracker](Gains-Tracker-EN.md).
- **Internet**: event, war and quest data (enemies, recommended level, story battles) is downloaded from Atlas Academy and cached.
- A file that Atlas does not have (404) is not requested again for 6 hours and is treated as missing. **Recalculate** ignores this record and requests it again. **Recalculate** also downloads a story battle file again when it does not match its quest.
- **While a script runs**, nothing is downloaded and only saved data is used. A notice is shown.

## Data per server

- **KR**: mission conditions, quest structure and enemies are calculated from the ended JP event data; only dates and names come from KR data. If the JP data cannot be downloaded, the KR data is used.
- **JP**: works as JP data appears on Atlas. Only the current step is shown.

## What it does not calculate

- Drop (collection) missions and random missions (only the count is shown). A manual mission that gates the story is treated as achieved with a "check yourself" note.
- Party conditions (servant, class) are shown only.
- The first clear of a new free quest is merged into the next runs of the same quest and shown as "× N (including the first clear)". If a story clear lies between them, they are not merged and the first clear stays in its own step.
- Scripted battles (waves with a battle-end condition) are counted by that condition: surviving N turns counts 0 kills, defeating N enemies counts exactly that many, and an unknown condition counts 0. The step shows a note.
- Story battles without enemy data count as 0 kills (the counts only get larger, never too small).
- Mission progress counts from the event start. A mission that opens after another one also counts the kills and clears made before it opens, so it can already be done the moment it opens.
- Counts are **calculated** from data. Random or summoned enemies can change the real count, so check progress in the game.
