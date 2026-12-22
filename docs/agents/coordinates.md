# Coordinates and image matching

## Measuring a screenshot

- Start from the calibrated game window. `FgoGameAreaManager` removes borders.
  Exactly 18:9 still uses the 16:9 layout. Wider windows use the wide layout,
  with side bars removed above 21:9. Include 16:10 and windowed tablets when affected.
- Use the game area's top left as the origin. Script height is 1440 and matching height
  is 720. `Transformer.toImage` scales a search region. `toScreen` adds the game offset
  for input. Check rounding on odd origins and sizes. Avoid adding the offset twice.
- Name locations in `scripts/.../locations/` and anchor them to the moving UI. Use
  `xFromCenter`, `xFromRight`, `yFromBottom` or the edge helpers as appropriate.
  Check derived rows, slot containment and tap locations after changing a template.
- Match the capture path. MediaProjection and the Shizuku mirror use the calculated
  capture size. For resized screenshots follow `ResizedScreenshotProvider` and
  `DroidCvPattern` (`INTER_AREA` to shrink, `INTER_CUBIC` to enlarge). For offline
  screenshot replay decode in color and use `cvtColor` as in the app. Direct grayscale
  decoding of sRGB screenshots can change scores. Load the template as the app does,
  including any `useColor` or alpha mask. See [assets](servers-and-assets.md).

Use the [shared crop tool](../../tools/templates/extract-template-asset/README.md). A raw display, a calibrated window and an already cropped game image can have the same dimensions. Preserve the original window size for `--match-frame W,H` and check the printed bounds. Use original captures for fractional-shift tests.

## Choosing a template threshold

1. **Measure before implementing or changing the detector.** Start from the upstream
   detector and the user's `minSimilarity` (default 0.80). An explicit argument overrides
   that setting. A match requires `score >= threshold`. These scores are not probabilities.
2. In the actual search region, score the correct locations and the strongest wrong
   candidates with `TM_CCOEFF_NORMED`. Include lookalikes, adjacent rows and screens
   without the target. Check affected KR and official JP layouts separately. For small
   scrolling icons also test fractional shifts from 0.0 to 0.9 match pixels on original
   captures. A half-pixel shift can cost a small template 0.15–0.20 in score.
3. Prefer the existing setting when it separates the samples reliably. Otherwise choose
   a detector-specific value with room on both sides of
   `highest false score < threshold <= lowest true score`. Recheck the crop and region
   below about 0.65 and justify any lower value. If the ranges overlap, improve
   the feature, region or mask, or add an independent check. Never lower the threshold
   on repeated misses or to make a test pass.
4. Verify on separate frames, including the resulting selection or tap. Record sample
   counts, capture conditions, score ranges, chosen threshold, misses and false positives
   in the PR or QA record. Report missing examples and unverified cases.

## Every aspect ratio from 16:9 to 21:9 (owner, 2026-10-30)

When a feature adds or changes screen coordinates:

1. Look at the screen at both ends first: a 16:9 frame and a 21:9 frame. A frame wider than
   21:9 is measured after removing its blue side bars, as `FgoGameAreaManager` does.
2. Build the coordinates the way original FGA covers every ratio in between: give each element
   the anchor it moves with — the left edge, the centre (`xFromCenter`) or the right edge
   (`xFromRight`) — and a wide value (`isWide`) where wide screens lay it out differently. The
   fork's `xFromLeftEdge` / `xFromRightEdge` add the measured wide edge inset
   (`WIDE_EDGE_INSET`, see [wide-screen measurements](../design/0012-widescreen-audit.md)).
3. Then verify it holds in between, not only at the two ends: matching both ends does not prove
   the anchor is right.

The game can change its layout in an update, so measured values are not fixed rules; when a
screen no longer matches, measure it again in the same way.

## Regression evidence

Record the game server, frame size, calibrated window, input pipeline, anchor, region, strong wrong matches and weak correct matches, false positives, misses and resulting tap or row. Test KR and official JP on separate validation frames. Distinguish replay evidence from the owner’s live beta results.
