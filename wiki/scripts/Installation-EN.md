# Installation

<div class="manual-example" markdown="1">

[![Installation · Example](../img/guide/advanced-EN.png){ width="320" }](../img/guide/advanced-EN.png)

<div markdown="1">

**Example**

Start with accessibility if you do not use root or Shizuku. Review the control mode in Advanced after installation.

</div>

</div>

## Supported Environment

- Supports **Android 7 and later** on ARM devices (`arm64-v8a` / `armeabi-v7a`).
- **Testing is limited to the KR (Korean) and JP (Japanese) servers.** Behavior on other servers has not been verified.
- Standard automation uses the Android accessibility service for gestures and works without root. In-app updates require Android 9 or later. Log collection requires Android 10 or later and, on official JP, root access.

## Download and Updates

- **[Latest stable APK](https://github.com/puruuun/FGA-Modified/releases/latest)**: Download and install `FGA-mod-<version>-arm.apk` from GitHub Releases.
- **Obtainium**: Add `https://github.com/puruuun/FGA-Modified` as a GitHub source or import [obtainium.json](../../obtainium.json). Obtainium tracks stable releases only (keep `Include prereleases` off).
- Current development betas are private. Older prereleases on GitHub do not track the current test build. FGA(beta) (`io.github.fate_grand_automata.beta`) installs alongside the stable app.

!!! warning "Install source"
    Do not install APKs downloaded from anywhere other than GitHub Releases and Obtainium.

### Coexistence and Updating

- The stable app is named **FGA(mod)** with package ID `io.github.fate_grand_automata.cardcount`.
- Because it uses a different package ID from the official FGA, **both apps can be installed side by side**.
- Existing FGA(mod) stable installations can be updated in place without uninstalling.
- To migrate scripts and support images from the official FGA, see [Import original FGA data](Original-FGA-Import-EN.md).

## Initial Setup and Permissions

After installing the app, configure the following items before running scripts:

1. **Accessibility Service**: Enable the FGA(mod) accessibility service from the app's prompt or Android system settings. To use Shizuku or root control instead of the Accessibility Service and screen capture, see [Taps and screenshots through Shizuku](Shizuku-EN.md). [Home and control status](Home-Controls-EN.md)
2. **Display over other apps (Overlay permission)**: Allow overlay permission so the floating play/pause control button can appear over the game.
3. **Storage folder**: Choose a folder to store support images and drop screenshots under **Options → Storage**.
4. **Battery optimization**: Tap **Options → Advanced → Disable battery optimization** and set FGA(mod) to unrestricted / not optimized so the OS does not stop the service in the background.

If you also want to use Log Collection, continue with [Log Collection Setup](Log-Collection-Setup-EN.md).

### Screen sharing

With the default screen capture on Android 14 or later, select **Entire screen** when prompted so tap positions match the captured game screen.

Other apps and notifications may be visible during sharing. Select **Cancel** if you do not want to share the screen. Capture through Shizuku or root skips this dialog.

## License

The license notice can be viewed inside the app under **Options → Advanced → License**. Like the upstream FGA, this project is distributed under the MIT License. The notices of the libraries the app contains are in **Open-source notices** on the same screen.
