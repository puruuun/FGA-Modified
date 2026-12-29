# Automatic Teapot / Storm Pod Use

<div class="manual-example guide-wide" markdown="1">

[![Automatic Teapot / Storm Pod Use · Example · Korean UI](../img/guide/launch-KR.png){ width="720" }](../img/guide/launch-KR.png)

<div markdown="1">

**Example · Korean UI**

With automatic setup on and only Teapot checked, visible Teapots are switched on and Storm Pods off.

</div>

</div>

## How to Use

1. Turn on **Options → Battle → Enable Teapot/Storm Pod control**. It defaults to ON for new configurations.
2. Select the KR or JP server and tap the Play button.
3. On the right side of the launcher, under **Item auto-use** (between **Refill** and **Limit**), set **Use Storm Pods** and **Use Teapots** shown side by side on one row. You can toggle each by tapping the checkbox or its label. If the labels are too narrow to fit on one line, they wrap onto two lines.
4. Checked means ON; unchecked means OFF. Tapping **OK** starts with the selected launch settings.

These two choices are remembered per server and are not stored inside an individual battle config's skill commands or card priorities. Both choices in the launcher start unchecked. Only when **Enable Teapot/Storm Pod control** is turned on will visible items be set to the ON/OFF states chosen in the launcher. If you import script configuration files onto another device, select these options again in the launcher.

| Launcher selection | State right before Quest Start |
|---|---|
| Both unchecked | Storm Pod OFF, Teapot OFF |
| Only Use Storm Pods checked | Storm Pod ON, Teapot OFF |
| Only Use Teapots checked | Storm Pod OFF, Teapot ON |
| Both checked | Storm Pod ON, Teapot ON |

When **Enable Teapot/Storm Pod control** is turned off, all checking and toggling of in-game item states is skipped. Your launcher selections are preserved while the entire item block is hidden. Turning the feature back on applies the launcher's selections. Previously saved explicit enable/ignore choices are kept, while unconfigured setups default to ON. On other servers, this control is currently skipped.

## Behavior

The launch sequence is **Support selection → 4 seconds → Party selection → 1 second → Item settings → 1 second → Quest Start**. Party selection retains its own 1.2-second and 1-second waits. After tapping Start, the flow continues: 2-second wait → story skip preparation → 5-second wait. These waits apply to all servers and scale with the general Wait Multiplier.

**Starting directly on the party confirmation screen is not supported.** Use the launch flow starting from support selection. If you already opened the item settings dialog manually, close it before starting.

The script taps the identical-looking main button once to tell whether it is a direct-toggle control or opens a dialog. If direct-toggle, it checks the changed state and sets the requested final state; a direct control that already matched the desired state is restored with a second tap. Items are consumed only when Quest Start is pressed, so this probe tap does not spend them.

If it opens a dialog, it checks **left = Storm Pod / right = Teapot** individually and changes only items whose state differs. After confirming both states on a fresh frame, it taps **Close** and verifies that the main item button returned to the requested state. If a change or closing cannot be verified, it stops before Quest Start. Quantity displays such as `0` or `0/9` are separate from ON/OFF and are not used for state detection.

If the party screen has no item button, it starts normally. In quests offering only one item, it controls only the visible item and never taps an unoffered item. When the game's **Fast Repeat** skips the party confirmation screen, the already-applied settings remain in use, and they are checked again on the next launch after support selection.

## Starting with Fixed Waits

To allow launching even if the party title image does not match, the title check, up to 3-second retry, 2-second post-check wait, and skip log were removed. All servers proceed through the 4s → 1s → 1s sequence above. On servers other than KR/JP or when auto-control is disabled, item actions are skipped while the 1-second wait is kept.

If an item icon or ON/OFF button is absent or uncertain, it proceeds to start without tapping items. Dialog title, Close button, and both switch checks are kept. If a transition, restoration, or close check fails after tapping an actual item button, it stops with the existing message (`Could not confirm the Storm Pod/Teapot settings or close the item dialog. Stopped before Quest Start.`).
