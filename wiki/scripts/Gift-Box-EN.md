# Gift Box

Running the **Gift Box** script on the gift box screen picks ember cards (experience cards). Silver embers are picked without reading a count; for gold embers the count (`×N`) left of the card is read, and only cards with at most **Max Gold ember set size** are picked. It stops once the gold embers picked reach **Max Gold ember total count**.

<div class="manual-example" markdown="1">

[![Gift Box · Example](../img/guide/gift-EN.png){ width="320" }](../img/guide/gift-EN.png)

<div markdown="1">

**Example**

With a stack limit of 3 and a total of 20, skip gold ×4. Collecting ×3 and ×2 adds 5 to the total.

</div>

</div>

## The count is read by the recognition engine

Gold ember counts are read by the app's OCR recognition engine only. The engine was measured on the KR and official JP servers, so it reads counts on those two servers only.

- **A card whose count cannot be read is skipped, not picked.** No count is guessed, and a skipped card does not count toward **Max Gold ember total count**.
- **When the engine cannot be used** (a build without the engine, a model that could not be prepared or loaded, an engine error during the run) every gold ember card is skipped and only silver embers are picked. The run does not stop and no message is shown. Servers other than KR and official JP behave the same way.
- Each skipped card and its reason (the engine's refusal reason, an engine error, or why the engine cannot be used) is written in the `GiftBox` lines of the log (`gold ember card at ... skipped, count unknown: ...`). These lines are logged **in every build** (release and beta).
