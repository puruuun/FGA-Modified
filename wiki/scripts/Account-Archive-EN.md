# Account growth history

Open **Tools → Account growth history** for the most recently updated account. In the account dashboard, tap the document with a bar chart just to the left of the settings gear. The report opens for the selected account. Tap the name at the top to switch if you have multiple accounts. Refresh reads the latest data on this device.

[![Korean example of the daily total bond chart](../img/guide/account-archive-KR.png){ width="320" }](../img/guide/account-archive-KR.png)

## Getting started

To read records saved on another device, import the file in [FGA data management](Script-Management-EN.md). You can view the history before login. The same server and account code link future records automatically.

1. Open an account that uses [log collection](Gains-Tracker-EN.md#log-setup) on KR or official JP. **Save automatically** is on by default. Collection remains a separate setting.
2. Check the folder in **Growth history settings**. If the FGA folder is unavailable or outside local storage, use **Choose a device folder**. This changes where the archive is saved and leaves the other FGA files in place.
3. To include days and logs still on this device from before the update, tap **Import recent records**. This adds missing daily summaries and logs for the selected account without duplicating existing records. Logs without a known owner, deleted data and fields that were never collected cannot be recovered.

## Reading the report

- Choose **Account**, **Resources**, **Bond points** or **Items** and tap a row to see its chart. If the categories don’t all fit, swipe left or right along the row. In landscape, the list sits beside the chart.
- **Account → Total bond** opens first. In the bond list, tap **Extra I** or **Extra II** to see the group total and expand its classes.
- **Quest clears** adds up recorded clears across quests. **Quartz spent on summons** estimates three Saint Quartz per recorded summon, excluding Friend Point summons. Tickets and discounted paid summons can make actual spending lower. Earlier dates without counters stay blank.
- The account section shows **Apple AP total**. Each golden fruit restores the recorded AP cap. Each silver fruit restores half the cap rounded up. Bronzed cobalt and bronze fruits add 40 and 10 AP respectively. See the currency list for individual counts.
- Bond levels and points have separate totals. Tap a class and scroll through its servants. If an old record contains only levels, the chart leaves points blank for that day.
- Under **Items**, open a group or tap the magnifying glass to search by name. Searching inside a group limits results to that group.
- **Long press the first metric to compare.** Tap other rows to add or remove them. Selections carry across categories. Scroll the labels above the chart to see all selected metrics. In portrait, tap **View chart** to return to the chart.
- Tap a name above the chart to remove it. Remove the last metric or tap **End comparison** to return to a single metric. Red bars in **Change** show decreases. Tap a minimum or maximum date to jump to that day.

[![Korean example comparing three items in landscape](../img/guide/account-archive-compare-KR.png)](../img/guide/account-archive-compare-KR.png)

Choose the last 7, 30 or 90 days ending at the latest record, all dates or a custom range. Daily, weekly and monthly points show the value on the last day of each interval. **Change** compares that value with the day before the interval. At the beginning of the history, the first recorded day is the baseline. A gap is an unknown value and is never counted as zero.

## Storage and privacy

The last observation for each game day is kept. A new game day starts at 04:00 on both supported servers. In **Growth history settings → Archived logs**, select a start date to review completed battle and out-of-script logs. A run can contain several battles.

Completed records first go to a bounded queue in the app. Files are then written under `capture/archive/KR/<account code>/<year-month>/` or the corresponding `JP` folder. The collector can supply records while the dashboard is closed. There is no periodic wake-up. No history can be inferred for time spent with collection off.

Files are compressed and unencrypted. A code is used instead of the game ID, but anyone with folder access can read the history. Automatic saves omit player names. Transfer ZIPs and imported profiles include the display name. Friend codes, credentials, raw responses and images are excluded. Switching off automatic saving or clearing recent in-app logs keeps exported files. They may survive uninstalling the app. Changing folders does not move existing files. Select the previous folder again to read them.

## Troubleshooting

- If records remain pending, check folder permissions and free space, then refresh. The archive also retries on app startup, on subsequent collection and when it opens. The queue holds at most 2,048 records or 16 MiB. Exceeding a limit or clearing app data before export can lose pending records.
- On an incomplete import or a missed entry, check the folder and retry **Import recent records**. Preserve damaged files and look for a working copy.
- If the details exceed available memory, select a shorter period. This leaves the archive intact.
- When changing accounts on one server, start collection before logging in. The archive follows existing collection rules for responses with no account ID. A later login does not repair earlier history automatically.
