# FGA data management

In **Tools → FGA data management**, the upper sections handle auto-skill scripts and support images. Use **Account data** below them to move growth history. To export one script, choose **Export** in the ⋮ menu of its editor.

<div class="manual-example" markdown="1">

[![FGA data management · Example](../img/guide/files-EN.png){ width="320" }](../img/guide/files-EN.png)

<div markdown="1">

**Example**

Export to save a setup to a file. Import to read a saved file back.

</div>

</div>

## Import scripts

- **Import script files**: pick one or more `.fga` files. Each file is added as a new script. A script with the same name is not renamed or replaced; you simply get another one. A file that cannot be read is only counted as failed and leaves no new script.
- **Import script folder**: pick the folder written by **Export all** in the original FGA. `.fga` files in subfolders are read too, and only files whose contents are identical to an existing script are skipped. A dialog then shows the imported, skipped and failed counts and the reason for each problem file. See [Import Original FGA Data](Original-FGA-Import-EN.md) for the details.
- **Import support images**: pick the original FGA storage folder or its `support` folder. Set the FGA(mod) folder first in **Options → Storage → Folder**; until then this row is disabled. Turn on **Overwrite existing images with the same name** to replace images that already exist (they are skipped by default).

## Export scripts

- **Export all**: saves every script to the folder you pick as `name.fga` and reports how many failed.
- **Export selected scripts**: opens a picker with every script. Narrow it with the server chips (All / KR / JP), check scripts under their folder headers, or use **Select all** to check or clear every script currently shown. Tap **Export N**, pick a folder, and only the checked scripts are saved. The picker starts empty each time you open it, with the chip on All. The button is disabled while nothing is checked. Checks stay when you change chips, and the count on the button is the total number checked.

For notes on moving files exported here into the original FGA, see the last section of [Import Original FGA Data](Original-FGA-Import-EN.md).

## Move account growth history to a new device

1. Open [Account growth history](Account-Archive-EN.md) on the old device and wait for pending writes to finish. Use **Import recent records** in history settings if you want to include recent logs that have yet to be archived.
2. Open **Tools → FGA data management → Account data → Export growth history**. Choose one account and save a new ZIP file. Repeat for each account. The server and the last six characters of the account code help distinguish identical names.
3. Move the file to the new device. Choose **Import growth history** in the same menu. Select a local history folder if prompted. Check the display name, server, dates and record counts before confirming.
4. Open **Tools → Account growth history**. You can view records before logging into the game. Collection for the same server and account code continues the history automatically. Item and servant numbers may appear until names are available.

The ZIP includes the display name, server, account code, saved daily metrics, currencies, items, servant coins, bonds, farming logs and other archived logs. It excludes login credentials, raw account IDs, network responses, settings and scripts. **The file is unencrypted. Keep it private and import only your own files.**

Importing the same file again does not duplicate records. If part of an imported history is missing or damaged, import the original ZIP again to recover it. For overlapping days the latest saved observation is shown. Local records win ties. Existing files remain intact. Keep the original until you check the new device.
