# Grand Support Craft Essence Conditions

Under **Battle Configs → Support → Preferred CEs**, configure your preferred CEs along with **Max-limit broken**, **Match both free slot & bonus-up (Bond/FP/QP/EXP) slot**, and **Bond CE effect preference**.

<div class="manual-example" markdown="1">

[![Grand Support Craft Essence Conditions · Example](../img/guide/preferences-EN.png){ width="320" }](../img/guide/preferences-EN.png)

<div markdown="1">

**Example**

When both slots are required, matching the regular slot alone is insufficient.

</div>

</div>

Tapping **Download images** at the bottom left of the **Preferred Servants** or **Preferred CEs** picker opens [Search and Save Support Images](Servant-Number-Portraits-EN.md) directly. Newly saved folders are automatically checked while preserving your existing selections, and tapping **OK** applies them to your config. Even if you tap **Cancel**, the downloaded images remain saved.

On KR, FGA locates each row using the support formation confirmation button image. Existing settings still work.

For Grand supports, FGA checks both the free slot and the bonus-up (reward) slot CEs. When **Match both free slot & bonus-up (Bond/FP/QP/EXP) slot** is enabled, each slot must hold one of your Preferred CEs. When **Max-limit broken** is enabled, it also checks MLB stars on the matching CE(s). For **Bond CE effect preference**, choose from **NP charge**, **Default effects**, or **Ignore** (`Ignore` applies no effect-icon condition).

**Bond CE effect preference** and **Match both free slot & bonus-up (Bond/FP/QP/EXP) slot** are displayed and applied only when **Grand Servant** is enabled under **Preferred Servants**. **Grand Servant** does not need a preferred servant: with only Preferred CEs it picks any Grand support that has the CE. When **Grand Servant** is off, both options are hidden and treated as ignored (no effect condition, and matching either slot passes) even if previously saved values remain. As a result, non-Grand supports will never be rejected by leftover NP settings.

Bond CE effect icons use the same template images and the same matching threshold (`0.60`) as the original FGA instead of the global Min Similarity, because the icons are small and even a half-pixel shift lowers the score.

**Required CE** appears under that switch when **Match both free slot & bonus-up (Bond/FP/QP/EXP) slot** is on and at least two CEs are preferred. Pick one of your Preferred CEs and a Grand support passes only when one of its two slots holds that CE and the other slot holds a different Preferred CE. The required CE may be in either slot. For example, with Chaldea Teatime, Chaldea Lunchtime and The Black Grail preferred and The Black Grail required, The Black Grail/Teatime, The Black Grail/Lunchtime, Teatime/The Black Grail and Lunchtime/The Black Grail pass, while Teatime/Lunchtime does not. With **Max-limit broken** on, both slots must be MLB, and the bond CE effect condition still applies. **None** keeps the previous behaviour exactly. Removing the CE from Preferred CEs resets the setting to **None**; turning off Grand Servant or Match both keeps the saved value but does not apply it.

To require one CE and accept anything in the other slot, no new setting is needed: turn on **Grand Servant**, turn off **Match both**, and put only that CE in Preferred CEs.

In the beta, when inspecting a Grand support row, the `FGA.SupportCe` log prints a single line with the CE scores and regions for the free and reward slots, MLB results, the bond-effect setting and NP/default-effect scores, the required CE with the slot that holds it (`required`, `requiredSlot`, `otherMatched`), and the final decision. If a support is not being picked, check this log together with your support settings.

To have the support list itself show only matching supports while log collection runs, see [Support list filter](Support-List-Filter-EN.md).
