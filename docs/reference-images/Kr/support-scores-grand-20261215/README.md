# Korean support score panels with a Grand score

15 grayscale 60x30 crops at 720p, cut by the support score scan of 1.8.5-beta.12 on the owner's tablet (LENOVO TB322FC, 3040x1904) in three scans of the KR support list on 2026-12-15, the first day of the KR Grand Coronation event. Each crop is the scan's own 720p field (`SupportScoreLayout.numberRegion`), so it holds only the score panel: no player name, portrait or account data.

All 15 show the compound display `+class/+Grand`. The planner checked every label against the scan's native-resolution crop of the same row. Grand scores are 0, 1 and 2: on that day no KR player had opened all 16 squares of a Grand board, so there is no `+16` yet.

`manifest.json` lists each file with its scan, row, label and the text the engine read in the scan. One crop (`014.png`, `+57/+0`) was read as `+571+0` there: the `/` taken for a `1`, which the format rule refuses, so the field stayed unknown and no value was given. The same miss was measured on JP (`owner-199-row-1`, `docs/qa/0025-stage-0-baseline.md`). Its case labels class 57 and Grand 0, which an unknown read passes, as for any label other than 62 and 16.
