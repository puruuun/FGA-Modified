# Walkthrough

**Shows the progress of a running event in the way that fits its type. It never operates the game; it only displays information.** Open it from **Tools → Walkthrough**.

<div class="manual-example guide-tall" markdown="1">

[![Walkthrough · Example](../img/guide/lottery-EN.png){ width="320" }](../img/guide/lottery-EN.png)

<div markdown="1">

**Example**

Check remaining rewards on the lottery tab. For quest suggestions, open the mission route.

</div>

</div>

## The walkthrough screen

1. **Tools → Walkthrough** lists the events that are running now. Tap an event to open its screen; the ← button at the top or Back returns to the list. When only one event is running, it opens directly without the list. Tapping a running event on the home screen opens the same screen.
2. If you have a KR or JP log collection account, pick it with the chips at the top. Without one the screen is shown without an account (the server follows the app language: Korean uses KR, others use JP).
3. Every section that applies to the event is shown, in the order mission, point, roulette.

| Section | What it shows |
| --- | --- |
| Mission | The [event walkthrough](Event-Mission-Route-EN.md), unchanged |
| Point | Current / last reward points with a bar, reached reward steps / total steps, the next reward and the points left. One line per point group when there are several |
| Roulette | Tickets (coins) held, the number used per spin, the spins you can do now and the boxes they cover (for example "7 + 60 draws"), and the draws per box. Box progress stays as "shown after it is confirmed" and is not shown yet |

- Reached rewards are counted as `points >= reward points`. The data cannot tell whether the reward was actually received in the game, so the app says "reached", not "received".
- The draws per box come from Atlas's box data (the sum of the item counts in each box). When boxes differ in size, the last (repeating) box is used.
- Boxes are counted from a fresh box: draws already made in the current box are not subtracted. A roulette with a fixed number of boxes is never counted past that number.
- Without account data, the point section shows only the total steps and the last reward points, and the roulette section shows only the number per spin and the draws per box.
- An event that has no mission, point or roulette (exchange or raid-only events) shows one line, "no progress can be shown for this event", with the period and the time left.
- When the event information cannot be downloaded and nothing is saved, the screen shows "Event information could not be loaded." with a **Retry** button.
- While a script is running, no event information is downloaded; only saved data is used.

## Past events (account dashboard)

The account dashboard (KR and JP accounts that have event records in the collected log data) has a **Past events** button at the bottom of the **Collection and records** tab. It opens the list below, and Back returns to Collection and records.

- The list shows the events the account joined, newest ended first. Names come from the account's own server and do not depend on the app language. Events without event quests (campaigns such as AP discounts or download celebrations) are left out. The event type (mission, point, roulette) is shown only when that event's information has already been downloaded.
- Whether the account joined is decided from its play records. An event is listed when the account has any of these:
  - a point record of that event;
  - a mission record of that event;
  - a clear of a quest in that event's wars, made during the event. When several events use the same war (a rerun, for example), a clear counts only for the events whose period holds the quest record's time.
- To match quest records to events, opening the list downloads Atlas's war list (`nice_war.json`, about 1.5 MB with compressed transfer) and keeps only the quest numbers of event wars. The original file is not kept, and it is downloaded again on the same schedule as the event list. When it cannot be downloaded, the list is built from point and mission records only, with the "only saved data is used" notice.
- Old events for which the game kept no record (no quest, point or mission record) may be missing from the list even if the account joined them.
- Each row shows the event period and a **Recorded** date: the earliest point or mission record time inside the event period, or else the quest record time. When no record time falls inside the period, no date is shown.
- Events that are running now leave the list, and one row, **Running events: N · open walkthrough**, takes their place. Tapping it opens the walkthrough screen.
- Records that are not in the event list (campaigns and the like) are not shown.
- Tapping a row opens the event's details. Only that event's information file and its war files are downloaded then. Opening the list downloads only the event list and the war list. An opened event stays in memory while the app is running.
  - Missions: completed missions / total missions. **Show missions** lists each mission as "Reward received" (with the date), "Achieved, reward not received" (with the date) or "Not done". The date of a received reward is the date of the last change, so it can be the day the reward was received rather than the day the mission was achieved.
  - Points: the final points and the reached reward steps.
  - Raid: the total damage and the number of days recorded.
  - Quests: clear counts. Free quests are sorted by count.
- For old events the game has deleted the mission records, and the screen says "No mission records remain." Only the quest clear counts are shown then.
- When the download fails the screen shows "Event information could not be loaded." with a **Retry** button. Nothing is downloaded while a script is running.
