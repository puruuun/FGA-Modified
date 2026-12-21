---
name: extract-template-asset
description: Locate or cut an FGA template from a supplied screenshot, check a script Region, or compare positive and negative matches before tuning an image detector.
---

# Extract and check an FGA template

Read [coordinates](../../../docs/agents/coordinates.md) and [assets](../../../docs/agents/servers-and-assets.md). Work on the owner's KR or official JP frames. Check which image actually loaded, including any En fallback.

## Before changing a detector

- Trace the caller, its search region, color or mask mode, current similarity override or user setting, and any row, slot or tap derived from a match.
- Keep original captures and working crops under local `build/`. Never commit an account capture. Only a sanitized regression frame used by a QA case belongs in `docs/reference-images/`. Work on a copy when using `censor_names.py`, which edits in place. Pass the copy path and one or more `X1,Y1,X2,Y2` boxes in that image's pixels. Inspect the result for names, account details and accidentally covered test pixels.
- Use the scripts next to this file. Pillow is required. Resizing a raw capture also uses OpenCV and NumPy. Substitute this skill's directory for `$skill` and use paths relative to the repository root.

## Locate and cut

1. Pass the 1440p script region. Use `--anchor center`, `right`, `left-edge` or `right-edge` for the corresponding helper and `--anchor-y bottom` for bottom offsets. Edge helpers apply the wide header inset. Do not add it again. For custom action offsets resolve the location expression first.
2. On a full display screenshot use `--window X,Y,W,H` for a calibrated game window in physical pixels, before removing game borders. Omit it for an ordinary full game window. For a frame that contains only the game area at matching scale, use `--match-frame W,H` with the original physical window dimensions before removing any borders. These dimensions recover the script anchors even if resizing rounded a wide frame to 18:9. Do not combine the two options. Use the original capture if the dimensions are unknown or the frame was clipped. Check the printed capture and game bounds.
3. Inspect the region and the enlarged grid. Choose stable UI pixels clear of variable text, names, scenery and animation. Add `--template` in region-relative matching pixels and review the verification image. Yellow marks the search region, green the candidate and red an optional match-based tap.

```bash
python3 "$skill/crop_template.py" build/shot.png --region=-590,180,190,120 --anchor right --out-dir build/crop
python3 "$skill/crop_template.py" build/shot.png --region=-590,180,190,120 --anchor right --template 48,31,21,11 --click-y 150 --out-dir build/crop
```

## Decide from measured scores

Before implementing, use the same search region and preprocessing on known positives, lookalikes, other rows and frames without the target. Start with the actual setting (default 0.80) or upstream override. Keep it if it separates the samples. Otherwise choose a local threshold above the strongest wrong match and at or below the weakest correct one. Below about 0.65, recheck the crop and background. If scores overlap, revise the region, template or checks. Do not lower the score after misses.

For small scrolling features test fractional shifts on original frames. Validate separate frames and the resulting slot or tap. Record score ranges, misses, false matches and remaining gaps. A visual crop alone does not prove a match. Only then place the reviewed template in the intended asset folder.
