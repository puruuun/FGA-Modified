# Support list filter

With log collection on, narrow the support list the game displays. The script still reads the screen and selects supports as usual.

KR and official JP each remember the filter switch, copied conditions and source.

<div class="manual-example" markdown="1">

[![Shared Challenge profile, JP Event and KR Farming profiles](../img/guide/profiles-EN.png){ width="365" }](../img/guide/profiles-EN.png)

<div markdown="1">

**Example · Use Farming on KR only**

1. Open **Tools → Support list filter → Add profile**, name it Farming and select **Korea** at the top of the editor.
2. Save your criteria and tap **Use as active filter**. Only KR receives the copy. JP keeps its current filter.
3. Enable log collection. In the play menu, open **Support filter**, check KR and the switch, then refresh any open support list.

</div>

</div>

| Where | Available profiles |
|---|---|
| Manage · Show all | Challenge, Event, Farming |
| Manage · Korea | Farming |
| Load in KR play menu | Challenge, Farming |
| Load in JP play menu | Challenge, Event |

**Show all** changes the management view. **All servers** lets either server load that profile. Challenge has no server badge and works on both.

!!! tip "After editing a profile"
    Save → copy to the target server again → check its filter switch → refresh the list in the game. Editing a profile leaves the previous copy intact.

## Turning it on

The requesting server’s filter applies during manual play too. Starting or stopping a script leaves it unchanged. Players with no matches are normally omitted, and nonmatching slots appear empty. See the exceptions below for followed players and lists with no matches.

Turn on log collection, open **Support filter** in the play menu and check **Support list filter**. Both filters start off on a new installation. On upgrade, both servers start with your previous switch and active conditions.

- With log collection off, the battle menu shows no support filter and nothing is filtered. The support list reaches the game as received.
- With log collection on, the button row at the bottom of the battle menu (the play button menu where you pick a battle config and start a battle) gets a **Support filter · On/Off** button. The same goes for that menu when it is opened from the support selection screen (the one that also shows the support image maker button): it is the same battle config list menu, and the button does not depend on the weekly mission button being shown. The menus of the other scripts (FP gacha, lottery, gift box and so on) show neither the button nor the panel and look as they did before the filter existed.

## Using it from the play button menu

**Support filter** opens the filter panel on the right. It shares that place with the weekly mission panel, so only one of them is open at a time. The filter panel is as wide as the battle config list on the left. It comes back open the next time the menu opens if it was open when it last closed (opening the weekly mission panel counts as closing it). The **Weekly mission clear** and **Support filter** buttons at the bottom look the same, and the button of the open panel is highlighted. While it is open, the run limits (runs, materials, CEs) stay visible in the middle. With the weekly mission panel open the limits are hidden as before, because the weekly route does not use them. The button is only in the battle menu, and the panel shows:

- **The Support list filter checkbox**: the same kind of checkbox as the options in the middle column; the whole row is tappable. Checked, the filter applies from that moment; unchecked, it stops at once. The state survives an app restart.
- **Conditions from**: where the current conditions came from (a battle config name or a profile name).
- **Every active condition**: servants (with the chosen ascension looks), CEs and MLB, skills, appends, NP level, final ascension, class score +62, the grand conditions (grand servant, grand score +16, grand class bond total, bond CE effect, both CE slots match), friends only. Each condition is one line, shown only when it is set.
- **Script** button in the **Take from** row: copies the support conditions of the battle config selected in the list on the left, whatever its support selection mode. Not available when no config is selected. A displayed ascension stored in the config is not copied, and the grand class bond total becomes **Off** (a battle config has no such item).
- **Profile** under **Take from** lists **All servers** profiles and profiles assigned to the current server. Choosing one copies its conditions, including ascension looks, to the current server only.
- **Filter result** shows the last result for the current server. Changing the conditions or switching the filter off clears that server's result.

**Script** and **Profile** both **copy** the conditions. Changing that battle config or profile later does not change the active filter: take or load it again. Conditions are not edited in the play button menu; that happens on the profile screen.

### Refresh the support list after switching

The game asks the server for the support list only when it does not hold one yet. If you switch the filter on or off or load conditions after the support selection screen was opened once, **refresh** the support list in the game to see the list with the new filter. FGA never makes the game ask for the list.

## Profiles

Under **Profiles** in **Tools → Support list filter** you can keep sets of conditions. Profiles are stored apart from battle configs and are not part of a battle config export (.fga).

- **Show all** lists every profile. **Korea** and **Japan** show only profiles assigned to that server. Changing tabs leaves both active filters unchanged.
- Choose **Add profile** and enter a name. At the top of the editor, set **Server** to **All servers**, **Korea** or **Japan**. Existing and new profiles default to **All servers**.
- Tapping a profile opens its editor: the same items as a battle config's preferred support screen, without the items only a script uses (NP images, friend names, friend requests). The grand items (grand servant, grand score +16, bond CE effect preference, both normal and bonus-up CE slots match) are applied by the filter, so a profile has them too. **Grand class bond total** is used by the filter only, so it is in a profile's editor only. **Import conditions from a battle config** copies a battle config's conditions into the profile.
- **Use as active filter** copies the conditions only to the assigned server. For an **All servers** profile, choose the destination. This keeps the profile assignment and filter switch unchanged.
- The menu on the right has **Rename** and **Delete**. Deleting a profile leaves the conditions already copied into the active filter.

A battle config's preferred support screen is the same as before the filter existed (no filter notes, no **Filtered** marks, no **Displayed ascension** item). **Displayed ascension** is chosen only in a profile's editor, which also marks each condition **Filtered** or **Screen reading only**. So conditions taken with **Script** carry no displayed ascension; it can only come from a **Profile**.

## Conditions the filter applies

Only servant slots that meet **all** set conditions stay.

| Condition | How the filter judges it |
|---|---|
| Preferred servants | One of the chosen servants. Empty: any servant |
| Displayed ascension | One of the looks chosen for that servant (stage 1, 2, 3, costume 1 to 5, and for Mash only also Paladin and Summer Swimsuit Ver.03). The stages are the in-game battle character stages; card art, icon and command card settings do not count, and a servant whose battle character was never set counts as the stage of its current ascension. None chosen: any look. A support whose owner set random display passes only when every look it can show is one you chose |
| Final ascension | The servant is fully ascended |
| Max skill levels | The chosen skills are level 10 |
| Append skills | The chosen appends are level 10 |
| NP level | At least the set level |
| Class score +62 | The class score board (boards 1 to 9) of that servant's class is fully open. A servant whose class is unknown does not match |
| Preferred CEs / MLB | One of the chosen CEs (with MLB on, that CE is MLB) |
| Grand servant | Only grand servant slots match. A normal support slot does not, even with the same servant |
| Grand class bond total | Off / 180 or more / 200 or more. Grand servant slots only. The support owner's total of bond levels over their servants of that class is at least the threshold. Extra classes are judged by the total over their whole grand group (Extra I: shielder, ruler, avenger, moon cancer; Extra II: alter ego, foreigner, pretender, the beast classes). Normal support slots are not judged by it. When nobody in the received list has this value, only this condition is skipped (see "Grand class bond total" below) |
| Grand score +16 | The grand board (16 squares) of that servant's class is fully open: each of saber to berserker has its own, shielder, ruler, avenger and moon cancer use Extra I's, alter ego, foreigner, pretender and the beast classes use Extra II's. An unknown class stops the filter (see below). A person without that grand board does not match |
| Bond CE effect preference | NP charge: a bond CE whose effect was switched to NP charge. Default effects: a bond CE whose effect was not switched. Ignore: not looked at |
| Both CE slots match | The grand servant's normal CE slot and its bonus-up CE slot both hold a chosen CE (with MLB on, each MLB). Off: either one |
| Required CE | Applies only with Both CE slots match on and at least two preferred CEs. One slot holds the required CE and the other holds a different preferred CE (with MLB on, each MLB). Rule details: [Grand support CE conditions](Support-Grand-CE-EN.md) |
| Friends only | People who are not friends are left out. Followed players count as friends and are never left out (see "Followed players" below) |

As in the script, final ascension, skills and appends apply only with at least one preferred servant. NP level shows only with a preferred servant and switches off when the last one is removed. Class score +62 applies with no preferred servant too (the filter reads the class of each received support). The grand conditions apply on the script's terms too: grand servant on its own (with only preferred CEs the filter keeps grand supports that hold the CE), grand score +16 whenever grand servant is on, with no preferred servant needed, the bond CE effect and both CE slots only with a preferred CE.

**Screen reading only** conditions (friend names, ascension by servant name + NP, the support class tab) are not applied by the filter.

### Grand class bond total

Some grand class skills scale with the support owner's total bond level in a class. The game's support screen does not show this value, so the filter reads the bond level total from the per-class statistics of the support owner that the game receives with the support list.

- **Where**: in a profile's editor, with **Grand servant** on, **Grand class bond total** shows under **Grand score +16**. Choose **Off**, **180 or more** or **200 or more**; the default is Off. Turning grand servant off sets it back to Off.
- **Grand servant slots only.** The filter finds the grand servant's class, and the slot stays only when the owner's bond total is at least the threshold. Saber to berserker count their own class only; an extra class counts its whole group, the same groups as grand score +16: Extra I adds shielder, ruler, avenger and moon cancer, Extra II adds alter ego, foreigner, pretender and the beast classes. An avenger grand servant, for example, is judged by the sum over those four classes. A person with grand servants in several classes is judged slot by slot, each by its own class. Normal support slots are not filtered by this condition.
- **Skipped in quests where the game sends no statistics.** The game server leaves these statistics out in some quests (some JP quests send them empty; KR sends them in the same form as JP since the Grand Coronation event of 2026-12-15). When nobody in the received list has a bond total, only this condition is skipped for that list and the other conditions still apply. With only this condition set, such a list is shown as received.
- When the list has statistics but a person has no value for a class, that class adds 0. So saber to berserker without a value are below the threshold, and an extra class is judged by the sum of the other classes of its group.
- The class is needed, so the servant list must be on the device, and choosing a servant of unknown class stops the filter (see "What stops the filter" below).
- The script's screen-reading support selection does not use this setting.

### How grand servants show

A person with a grand servant that matches stays, and **that person's other grand servants that do not match are not shown**. Someone with a grand servant in every class keeps only the matching ones, so the other class tabs do not show that person's other grand servants. The same holds without any grand condition: with only a preferred servant, for example, the grand servants of the people who stay that are not that servant are not shown. Grand servant slots are never emptied; a grand servant that does not match is left out of the list. One exception: a grand servant that the same person also shows in a normal support slot that matches stays in the grand list. With grand servant on, normal support slots do not match, so the normal servant slots of the people who stay become empty; the script does not pick a row without the grand label either.

**KR has no grand servants yet.** The KR support list carries no grand slots, so with grand servant on nobody matches on KR. The first person in the list is then kept without servants, as described below, because the game stops responding to an empty list. When grand servants come to KR, the same rules apply.

### When nobody matches

When nobody in the list matches, the first person in the list stays without servants (every slot empty, no grand servants), because the game's support screen stops reacting to its buttons when the list is completely empty. The result line still says "0 of N shown". That person has no servant to pick, so refresh the list or change the conditions.

### Followed players

A followed player always stays in the list, whatever the conditions (friends only included). Their matching servant slots stay as received and the others become empty; with no matching servant they stay without servants (no grand servants either). The game receives followed players in the support list even in quests that do not show follow supports, and its support screen stops reacting when one of them is missing.

- A followed player kept without servants is not counted as shown in the result line.
- When no player other than the followed ones matches, the first such player still stays without servants as described above, even with followed players in the list, because most quests do not show follow supports.

## What stops the filter

With the toggle on, the filter still does not run in these cases, and the panel shows the reason in red.

- **An entry that cannot be matched to a game ID**: an image of your own, for which the servant or CE is unknown, could hide the supports you want, so the filter does not run. The entry is named. Built-in images and images from **Download images** can be matched.
- **Class score +62, grand score +16 or grand class bond total on with a chosen servant of unknown class**: the classes that can be matched to a class score board are saber, archer, lancer, rider, caster, assassin, berserker, shielder, ruler, alter ego, avenger, moon cancer, foreigner, pretender, beast and the two beast classes in JP's board 9 (Atlas's beastEresh and unBeastOlgaMarie). Grand score +16 needs the same classes to find the class's grand board. The grand class bond total also looks up the total of the servant's class. With a servant of another class chosen and one of these conditions on, every support of that servant would be hidden, so the filter does not run and the servant is named.
- **No servant list for the class score, the grand score or the grand class bond total**: telling a servant's class needs the servant list on the device. The friend manager, the account dashboard and the image download get it. The filter never downloads it.
- A support list in a shape the filter does not expect reaches the game as received.
- With log collection off, the filter does nothing.

## Safety limits

- Nothing the game sends to the server is changed, and no request is added.
- Only the support list response changes. Matching servant slots and everything else stay as received.
- With log collection off or the toggle off, the support list reaches the game as received.

## Changes from earlier versions

The **Support list filter** switch of each battle config and the "Preferred mode only" rule are gone. On update, once:

- The manual filter's conditions stay the active conditions and are also saved as a profile named **My filter**.
- The manual filter's switch becomes the toggle.
- The battle configs lose their switch value; their other support settings stay. A .fga exported earlier still imports.
