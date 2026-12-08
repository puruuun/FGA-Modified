# Event Mission Route

**The account dashboard calculates the quests and counts that fill the missions of the running events with the least AP, and lists them. It does not operate the game.**

It appears as the **Event missions** tab for log-collection accounts on the KR and JP servers, once the account has event mission data.

## What it shows

In the dashboard **Overview**, the "In progress" block gets one line per event with `missions done / total`. Tapping it opens the **Event missions** tab. For every running mission event the tab shows:

- the event name, end time, number of missions done, and the age of the account data (`Based on data from N minutes ago`);
- the **route**: spot name, quest name, AP and count per quest, and the total AP. Turning a quest's switch off recalculates without it; it stays under **Left out** so you can turn it on again. The switch state is kept only while the screen is open;
- the **Recalculate** button, which downloads the event and war data again and recalculates;
- **Check by hand**: missions that are not calculated, such as drop collection, with the remaining count;
- **Waiting**: missions with an opening time, prerequisite missions or quests to clear first;
- **Locked quests** and **Quests without enemy data**, with the reasons;
- missions with a party condition are only marked `Party needed`.

## What it needs

- **Log collection**: mission progress and quest clears are read from the collected account data. Without it, progress is not counted and the tab says so. See [Log Collection](Gains-Tracker-EN.md).
- **Internet**: event, war and enemy data come from Atlas Academy and are cached.
- **While a script is running**, nothing is downloaded and only saved data is used. A notice says so.

## Data per server

- **KR**: events and wars use KR data, and enemy lineups use the finished JP event data. If the KR event has no missions yet, the JP missions of the same event are used and the tab says so.
- **JP**: works as the Atlas data arrives. Right after a JP update it may not be ready.

## What is not calculated

- Drop (loot) missions and random missions (only counted).
- Party conditions (servant, class) are only noted, not calculated.
- Quests that need story progress are listed as locked.
- The route is the **minimum count** by the data. Random or summoned enemies can make the real count differ, so check the progress in the game.