# Korean support score panels with a Grand score

127 grayscale 60x30 crops at 720p, cut by the support score scan of 1.8.5-beta.12 on the owner's tablet (LENOVO TB322FC, 3040x1904) in fifteen scans of the KR support list on 2026-12-15, the first day of the KR Grand Coronation event (the 64 crops `063.png` to `126.png` come from the scans of 17:11 to 17:56 on the tablet's beta.12). Each crop is the scan's own 720p field (`SupportScoreLayout.numberRegion`), so it holds only the score panel: no player name, portrait or account data. Crops with the same pixels are kept once.

116 show the compound display `+class/+Grand` (Grand 0 to 16, among them `+50/+16` and `+62/+16`) and 11 the ordinary `+class`. The planner checked every label against the crop.

`manifest.json` lists each file with its scan, row, label and the text the engine read in the scan. Five crops were read with the `/` taken for a `1` after a `7` (`014.png` `+571+0`, `021.png` `+571+4`, `022.png` `+571+5`, `056.png` and `057.png` `+171+7`), which the format rule refuses, so those fields stayed unknown and no value was given. The same miss was measured on JP (`owner-199-row-1`, `docs/qa/0025-stage-0-baseline.md`). Their cases carry the true labels, which an unknown read passes, as for any label other than 62 and 16.

The new crops hold six more reads with the `/` taken for a `1` (`096.png` `+391+7`, `099.png` `+371+15`, `107.png` `+621+7`, `110.png` and `111.png` `+171+0`, `119.png` `+471+6`) and one (`066.png`, true `+62/+16`) where the second `+` was read as `÷` (`+621÷16`) as well. Their cases carry the true labels. The slash repair and the division sign rule read all seven (`docs/qa/score-slash-repair.md`).
