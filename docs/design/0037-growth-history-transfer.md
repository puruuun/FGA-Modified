# Account growth history transfer

Issue [#1190](https://github.com/puruuun/FGA-Modified/issues/1190) extends [local history](0036-account-archive.md). This is a manual, single-account transfer. Cloud sync and device-wide backups remain separate.

## Flow

Open FGA data management in Tools. Script imports, support images and exports keep their existing contracts. A separate Account data group opens the Android document picker. Export one account to a new file. Import validates the complete file, shows its name, region, coverage and totals and asks for confirmation. Cancel leaves the destination unchanged.

A report without a local login is browsable from Tools. Imported accounts do not enter the active capture index, dashboard or widgets. A subsequent login resolves to the same pair of region and owner code. The live account supplies the current display name and live preview. Matching never uses the display name.

## Storage and failure behaviour

The portable file contains a display name, region, existing owner code and versioned archive packs. It includes daily metrics, item and coin balances, bonds, runs and out-of-run records. It omits raw account IDs, session and login material, settings, raw traffic and images. The file is not encrypted. The app warns the user to keep it private.

Read one pack at a time with limits on input, part and row sizes. Verify owner, date, group, daily revision and timestamps, reject incomplete or corrupt data, and derive all destination paths from validated fields. Publish a separate read-only copy in the selected archive folder only after its contents verify. Never remove or overwrite a local pack. Before publishing, reopen the destination and verify the complete copy against the file digest. Track monthly file lists in the local receipt so browsing can report missing records without loading all days. Refuse partial exports. Treat the same ZIP as a duplicate only after checking the existing copy. If it is damaged, publish a new verified copy and read only that generation. Ignore incomplete imports. Reopening or re-importing a file must not duplicate records. Prefer newer complete days, prefer the original local day on a tie, and keep a single copy of a run by its original key. Moving the archive folder is outside this feature.

## Review and acceptance

Risky work covers user-selected file I/O and shared archive readers. There is no conversion of stored data. Verify duplicate imports, interrupted writes, rejected contents, overlap, offline reading on a new installation, KR/JP separation, matching after a later login, re-export, log browsing and the unchanged script actions. Use synthetic data. Do not keep charts, all history rows or file handles in an application service.
