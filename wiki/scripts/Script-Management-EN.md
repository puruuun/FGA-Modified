# FGA Script Management

**Tools → FGA script management** is the only place to import and export auto-skill scripts (battle configs). The auto-skill list has no import or export buttons. To export a single config, use **Export** in the ⋮ menu at the top right of its editor.

<div class="manual-example" markdown="1">

[![FGA Script Management · Example](../img/guide/files-EN.png){ width="320" }](../img/guide/files-EN.png)

<div markdown="1">

**Example**

Export to save a setup to a file. Import to read a saved file back.

</div>

</div>

## Import

- **Import script files**: pick one or more `.fga` files. Each file is added as a new script. A script with the same name is not renamed or replaced; you simply get another one. A file that cannot be read is only counted as failed and leaves no new script.
- **Import script folder**: pick the folder written by **Export all** in the original FGA. `.fga` files in subfolders are read too, and only files whose contents are identical to an existing script are skipped. A dialog then shows the imported, skipped and failed counts and the reason for each problem file. See [Import Original FGA Data](Original-FGA-Import-EN.md) for the details.
- **Import support images**: pick the original FGA storage folder or its `support` folder. Set the FGA(mod) folder first in **Options → Storage → Folder**; until then this row is disabled. Turn on **Overwrite existing images with the same name** to replace images that already exist (they are skipped by default).

## Export

- **Export all**: saves every script to the folder you pick as `name.fga` and reports how many failed.
- **Export selected scripts**: opens a picker with every script. Narrow it with the server chips (All / KR / JP), check scripts under their folder headers, or use **Select all** to check or clear every script currently shown. Tap **Export N**, pick a folder, and only the checked scripts are saved. The picker starts empty each time you open it, with the chip on All. The button is disabled while nothing is checked. Checks stay when you change chips, and the count on the button is the total number checked.

For notes on moving files exported here into the original FGA, see the last section of [Import Original FGA Data](Original-FGA-Import-EN.md).
