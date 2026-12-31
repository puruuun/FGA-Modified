# Chaldea conversion fixtures

`user-share-url.txt` is the battle share URL supplied for this feature. Its expected
command is `ghi1x31ih3gt2acbdefj654`, independently supplied by the user.

`converter-parity.json` contains that battle, two examples embedded in the reference
converter, and focused battles for party changes, skill targets, NP type changes, choice
buttons, leaving servants (self-destruct and retreat), sacrifice NPs and turn boundaries.
Expected strings were evaluated with `convertToFga` of
[Unic31/fgo-converter at c4b6571755d84c9b8817a0b5e2baae250e79678e](https://github.com/Unic31/fgo-converter/blob/c4b6571755d84c9b8817a0b5e2baae250e79678e/src/lib/converter/convert.js),
fed by its own `fetchSvtDetails` and `fetchMcDetails` from `atlasApi.js` with the `fetch`
calls answered from each case's `metadata`. The functions were run in node, isolated from
the UI and the usage counter; a metadata key that is missing answers like a failed request.
The first 35 cases were first evaluated with `fncConvert` of
[1c95510bea01c49313f4b17ebcd9e196b385542f](https://github.com/Unic31/fgo-converter/blob/1c95510bea01c49313f4b17ebcd9e196b385542f/src/routes/converter/%2Bpage.svelte).

For Space Ishtar's three choices (`np-change-1100900-1` through `-3`), the reference
outputs were `b24`, `b34` and `b14`. The fixtures use FGA v3107's dedicated NP buttons
`b[Np3B]4`, `b[Np3C]4` and `b[Np3A]4` so the buttons stay fixed with a smaller front line.

Metadata keys are `svt-<id>`, `MC-<id>` and `skill-<id>`. Real skill and NP data was read
from the public Atlas Academy JP `nice/svt` and `nice/skill` endpoints on 2026-12-07 for the
servants 404200, 1102200, 403900, 1101600, 1100100, 1002200, 605200, 1100900, 200100,
2300600, 2301100, 204900, 304800 and 205000. Only fields used by conversion are retained.
Cases with ids from 10002 to 10015 use synthetic metadata for branches that real data
cannot reach (sacrifice NP, choice-dependent leave, leave after an NP, revive before death,
trigger chain depth, HP drain threshold, NP type change that flips single and all target).
These are output compatibility tests; they do not assert that the reference converter
handles every game gimmick or party transition correctly in-game.

`reported-target-share-url.txt` is the second user-supplied link, for quest 94146807.
Its enemy target is index 4 in a six-slot layout with only slots 1, 3 and 5 occupied.
The reference produces `t-1defab1cgix31hgj54`, which isn't valid FGA syntax. The
`reported-target-battle.json` fixture retains the relevant real JP metadata.
With the ignore-enemy-targeting option enabled, the expected command is
`defab1cgix31hgj54`; with it disabled, import returns a targeting error.
All baseline cases also test omission of enemy commands without changes to
skills, ally targets, choices, party changes or attacks.
