# Korean NP labels captured on 2026-10-17

38 anonymous 448x52 grayscale name-panel crops from 20 normal/append screenshots. The game viewport was 1920x1080, normalized to the production 1280x720 matching viewport. Only servant/NP names and the Lv. label are included; player names stay outside these crops. Normal/append pairs intentionally preserve the same NP pixels.

Manual labels cover NP levels 1 through 5 across 19 support candidates collected by scrolling and refreshing. Merlin's white Lv.1 marker matched the existing template at .732, below the previous .75 recovery proposal threshold, which is why the KR recovery proposes candidates at .72 (`KR_RECOVERY_PREFIX_SIMILARITY`); the engine's read of the suffix still decides the level. The labels are the exact levels in `manifest.json` (a cropped label without the Lv. marker or the digit has none).

Only device QA `cases/support.json` (and the Rust model tests under `native/fga-ffi/tests`) use this folder; they check the labels through the production reader and the engine. Full source frames are also replayed locally through the Android production readers and selectors.
