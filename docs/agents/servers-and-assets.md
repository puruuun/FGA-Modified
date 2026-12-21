# Game servers and assets

`app/src/main/assets/{En,Jp,Cn,Tw,Kr}/` hold per-server template images, named by `Images`
enum entries (`scripts/.../Images.kt`). `ImageLoader` looks up the current server's folder
and **falls back to `En`** when the file is absent, so only add a server-specific copy when
the artwork differs. On JP, if the current image does not match, `IFgoAutomataApi.findImage`
also checks the `En` image for TranslateFGO. `assets/Support/` holds built-in servant and CE images.
For the matching scale, search area and similarity measurements see [coordinates.md](coordinates.md).

Keep original screenshots and temporary crops under local `build/`. Commit only the needed
app assets and anonymized regression images referenced by a device QA case. Remove player
names and account data, then verify the test pixels are intact. Store regression images in
`docs/reference-images/<Server>/<category>/` with the game area scaled to 720 pixels high.
The entire frame can be taller when it includes letterboxing. Keep the original locally
for sub-pixel tests and future crops.

Templates are cut from the owner's screenshots first (`extract-template-asset`). Only when no
screenshot of a screen can be had does the `apk-template-asset` skill
(`.claude/skills/apk-template-asset/`) draw one from the APK. Its "When to use this skill" section says
which element types may be used that way and what margins they must clear on real screens.

## NA: not a target

The owner decided on 2026-11-20 that the fork's features are for KR and official JP only. NA cannot be
checked on a device, so no NA branches, templates or tests are added for the fork's features. Upstream NA
behaviour and the `En/` templates stay as they are, and upstream syncs keep merging them.

Server choice and app language are independent: a user can run the JP server with the app's
UI in English, or the EN server in Korean. Don't assume they're coupled when reading prefs or
adding server-specific behavior.
