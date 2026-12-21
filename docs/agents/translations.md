# Localization

`app/src/main/res/values/localized.xml` holds the English source of every translatable
string — add and edit them there, in the source tree. `values/strings.xml` is only for
`translatable="false"` values (app name, server names, links, language labels).

The fork does not use POEditor, upstream's crowd-translation service (owner, 2026-10-30). The
translated `values-*/localized.xml` files are edited in the repo like any other file. The
`MissingTranslation` lint errors for languages the fork does not maintain are expected.

For feature descriptions update the [manual](docs-site.md). During a [sync](upstream-sync.md), separate upstream changes from owner translations. Check string IDs, placeholders, escaping, plural forms and the rendered text on the affected screens. Preserve official names when fixing length issues.

## Who owns which translation

- **Korean (`values-ko`) and Japanese (`values-ja`)** belong to the owner. The owner reviews
  them and has them fixed directly in the repo; a fix needs no other approval.
- **Every other language** (Chinese, Vietnamese, …) follows upstream: take upstream's files as
  they are and do not edit them in the fork.

## Translations in an upstream sync

See [`upstream-sync.md`](upstream-sync.md) for the merge itself. For strings:

1. **Upstream changed a translation** the fork never touched: take upstream's text.
2. **Both sides changed the same string** (a conflict, or a Korean/Japanese text the fork had
   already rewritten): do not pick one yourself. List each string with the fork text and the
   upstream text and let the owner choose.
3. **Upstream added a new English string**: the owner decides its Korean and Japanese text.
   Propose a draft for each, mark it as a draft, and use the owner's wording once they give it.
4. **Other languages**: take upstream's text, conflicts included.

The Korean names of the default support servants (`servant_name_*`) follow upstream's official
full names, for example 마슈 키리에라이트 and 스카사하=스카디 (owner, 2026-11-07, v3070 sync).
Take upstream's changes to them under rule 1.

## Default support images carry translated names

`app/src/main/assets/Support/servant/<Name>/` and `app/src/main/assets/Support/ce/<Name>.png`
ship the default servants and craft essences. Those English names *are* the identity of a
support entry — they are the keys written to preferences and the names matched against the
extracted image files — so never translate them in place. The UI shows a translated label
instead, resolved through `SupportNameResources`
(`app/src/main/java/io/github/fate_grand_automata/util/SupportNameResources.kt`), which maps
each servant folder name and each CE file name (minus the extension) to a string resource.

When adding, renaming or removing built-ins, reconcile all four items.

1. Check the servant folder or CE PNG in `assets/Support/`.
2. Match the English, Korean and Japanese resources.
3. Map the folder or extensionless CE name in `servantNameResIds` or `ceNameResIds`.
4. Check `builtin-ids.json` (CE names here include the extension). If the IDs or asset
   keys change, review the tables and manual written by `tools/chaldea/generate_builtin_ids.py`.
   A display-only edit needs no ID regeneration.

A missing entry fails silently: the lookup falls back to the raw English name, which is also
how user-added custom supports are meant to display. A rename that skips step 3 breaks the
mapping the same quiet way, so the existing translation just stops being used. A new name
needs its Korean and Japanese strings in the same change; other languages fall back to English
until upstream adds them.

### Looking up official names

Take translated servant and CE names from the game data on [Atlas Academy](https://atlasacademy.io)
rather than translating them by hand. The language folders map to servers: `values-ja` → JP,
`values-b+zh+CN` → CN, `values-b+zh+TW` → TW, `values-ko` → KR.

- Search by English name: `https://api.atlasacademy.io/basic/NA/servant/search?name=<name>`.
  For an entry that isn't on NA yet, or to look up many at once, download
  `https://api.atlasacademy.io/export/<region>/basic_servant.json` (CEs: `basic_equip.json`).
  Find the ID by its JP or NA name, then read the other regions' names under that same ID.
  Keep only `type` `normal`/`heroine` (servants) or `servantEquip` (CEs).
- One JP name can belong to several servants (Jalter Avenger and Berserker, Skadi Caster and
  Ruler). Choose by class to match the asset.
- If the ID is missing from a region's export, the servant or CE isn't released there yet.
  Leave the string out; the app then falls back to English.
- Short names a region uses in battle are in the `nice` endpoint
  (`/nice/<region>/servant/<id>`) under `ascensionAdd.overWriteServantBattleName`.

Use full official Korean servant names. Treat 15 characters as a prompt to check
layout and truncation, never as a reason to silently shorten the Korean name.
Keep Japanese servant labels concise and distinguish variants by class when needed.
Use full official CE names. Preserve the English keys when updating display labels.
