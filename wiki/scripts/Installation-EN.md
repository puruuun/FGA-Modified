# Installation

## Supported Environment

- Supports **Android 7 and later** on ARM devices (`arm64-v8a` / `armeabi-v7a`).
- **Testing is limited to the KR (Korean) and JP (Japanese) servers.** Behavior on other servers has not been verified.
- FGA(mod) reads the screen and taps via Android's Accessibility Service without requiring root access.

## Download and Updates

- **[Latest stable APK](https://github.com/puruuun/FGA-Modified/releases/latest)**: Download and install `FGA-mod-<version>-arm.apk` from GitHub Releases.
- **Obtainium**: Add `https://github.com/puruuun/FGA-Modified` as a GitHub source or import [obtainium.json](../../obtainium.json). Obtainium tracks stable releases only (keep `Include prereleases` off).
- **Development beta APK**: Listed with a `beta` tag in [all releases](https://github.com/puruuun/FGA-Modified/releases). Betas use a separate package (`io.github.fate_grand_automata.beta`, app name `FGA(beta)`) and install alongside the stable build (`io.github.fate_grand_automata.cardcount`).

!!! warning "Install source"
    Do not install APKs downloaded from anywhere other than GitHub Releases and Obtainium.

### Coexistence and Updating

- The stable app is named **FGA(mod)** with package ID `io.github.fate_grand_automata.cardcount`.
- Because it uses a different package ID from the official FGA, **both apps can be installed side by side**.
- Existing FGA(mod) stable installations can be updated in place without uninstalling.
- To migrate scripts and support images from the official FGA, see [Import original FGA data](Original-FGA-Import-EN.md).

## Initial Setup and Permissions

After installing the app, configure the following items before running scripts:

1. **Accessibility Service**: Enable the FGA(mod) accessibility service from the app's prompt or Android system settings. To use Shizuku instead of the Accessibility Service and screen capture, see [Taps and screenshots through Shizuku](Shizuku-EN.md).
2. **Display over other apps (Overlay permission)**: Allow overlay permission so the floating play/pause control button can appear over the game.
3. **Storage folder**: Choose a folder to store support images and drop screenshots under **Options → Storage**.
4. **Battery optimization**: Tap **Options → Advanced → Disable battery optimization** and set FGA(mod) to unrestricted / not optimized so the OS does not stop the service in the background.

If you also want to use Log Collection, continue with [Log Collection Setup](Log-Collection-Setup-EN.md).

### Screen sharing

On Android 14 and later, FGA requests the **entire screen** so that positions it reads from the game match where it taps. If your device offers a choice when the service starts or asks again after capture stops, select **Entire screen**.

Other apps and notifications may be visible during sharing. Select **Cancel** if you do not want to share the screen. Capture through Shizuku or root skips this dialog.

## License

The license notice can be viewed inside the app under **Options → Advanced → License**. Like the upstream FGA, this project is distributed under the MIT License. The notices of the libraries the app contains are in **Open-source notices** on the same screen.
