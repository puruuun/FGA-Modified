# Battle Config Folders

When you have many battle configs, you can group them into collapsible folders. Folders are only for organizing the list; battle behavior is identical to having no folders.

<div class="manual-example" markdown="1">

[![Battle Config Folders · Example](../img/guide/folders-EN.png){ width="320" }](../img/guide/folders-EN.png)

<div markdown="1">

**Example**

For two setups with the same name, put “3 turns” and “6 turns” on the first line of their notes.

</div>

</div>

## Screen Layout

- **Wide screens** (tab content at least 840 dp wide, for example a tablet in landscape): the config list (320 dp wide) is on the left and the editor of the selected config is on the right. Tap a config in the list to show it in the editor.
  - The editor's header shows the config name with a pencil button and the ⋮ menu (export, copy, delete) at the right end. A small line under the name shows the last run time, its result, and "N of the last 100". With no record it says "No run record yet".
  - The pencil turns the name into a text field in place. Type the new name and tap ✓ or Done on the keyboard to save it, or ✕ to cancel. A blank name is not saved.
  - Choose **Add a note** below the name. The editor previews three lines. Tap to expand or use the pencil to edit, then save or cancel.
  - The other cards (command, card priority, support and so on) are the same as in the narrow editor.
  - The **New config** button under the list creates a config and opens it in the editor.
  - Copying a config selects the copy; deleting selects the next config in the list (the previous one if it was last). With no configs left, an empty state with the new-config button is shown.
  - The selection is kept when you switch tabs or rotate the screen.
- **Narrow screens** (below 840 dp): only the list is shown. Tapping a config opens the editor full screen, where the name card at the top is renamed the same way with its pencil. New configs are created with the button at the bottom right.
- **Export / Import**: the list has no import or export buttons; use [FGA Script Management](Script-Management-EN.md). In selection mode the header shows **Move to folder** and **Delete**.

## Top of the List: Server Chips and Sort

- **Server chips**: "All N" and one chip per server that has configs ("KR 7", "JP 12" and so on). Tap a chip to show only that server's configs; the chip you chose is remembered. Servers without configs have no chip, and if the chosen server has no configs any more the list goes back to "All". Configs with no server are shown under "All" only.
- **Sort**: **By name** (default), **Recently used** or **Most used**; your choice is kept after a restart.
  - By name: alphabetical, ignoring case.
  - Recently used: configs run most recently in the battle log first, then configs never run, by name.
  - Most used: configs with the most records among the newest 100 battle log records first (ties go to the larger total of runs), then the rest by name.
  - The sort applies inside folders and among unfiled configs. Folders themselves stay in name order.
- Rows show the name, server and the first line of any note. Change the sort order below the server chips.
- Configs that are in no folder are listed after the folders, with no header of their own.
- Battle log records are linked to configs by config ID (recorded from this version on). Records from earlier versions count for a config only when exactly one config has that name; with two or more configs of the same name they count for none. Renaming a config keeps its later records.

## Creating Folders and Moving Configs

1. Long-press a config in the **Battle Configs** list. Selection mode turns on and a checkbox appears to the left of each config; you can tap other configs to select them together.
2. Tap the **Move to folder** button at the top.
3. Choose an option in the dialog:
   - An existing folder name: moves the selected configs into that folder.
   - **New folder…**: enter a folder name and tap **OK**. An error is shown if the name is blank or over 30 characters. If an existing folder differs only in letter case, that existing folder is reused.
   - **Remove from folder**: moves the selected configs out of their folder.
4. Once moved, selection mode closes and the target folder appears expanded.

## Appearance in the List

- Folders have only a single level; folders appear first in alphabetical order, followed by unfiled configs (inside and outside folders the chosen sort applies).
- Tap a folder row to expand or collapse it. The row displays the number of configs inside.
- The configs of an expanded folder follow its folder row. Configs outside a folder row are unfiled.
- Every time you open the list, all folders start collapsed. Expanded states are not saved.
- Grouping applies within the configs left by the server chip. A folder shows only the chosen server's configs.
- In selection mode, if a collapsed folder contains selected configs, `"N selected"` is displayed on the folder row.
- Removing or deleting the last config inside a folder automatically removes that folder. There is no separate rename or merge action—simply move configs to a folder with the new name.

## Launcher Screen

- The config picker in the battle launcher shows the same folder boxes as the Battle Configs list. Folders that have no configs usable on the current server are hidden.
- The folder containing the last-selected config opens expanded automatically and scrolls that config into view. Other folders start collapsed, and if a collapsed folder holds the selected config, the folder row displays `"Folder · Config name"`.

## Exporting and Importing

- Exporting to a `.fga` file also saves the folder name, and importing restores the config into that same folder. Copying a config also preserves its folder.
- Older `.fga` files without folder metadata import as usual without a folder.
