# Taps and screenshots through Shizuku

<div class="manual-example" markdown="1">

[![Taps and screenshots through Shizuku · Example](../img/guide/advanced-EN.png){ width="320" }](../img/guide/advanced-EN.png)

<div markdown="1">

**Example**

Choose the control mode in Advanced, then check the connection on Home.

</div>

</div>

[Shizuku](https://shizuku.rikka.app) lets FGA tap, swipe and take screenshots **without the Accessibility Service or the screen capture permission**. The feature comes from the original FGA (upstream). The setting is off by default; while it is off, FGA keeps using the Accessibility Service and screen capture (or root screenshots) as before.

Use it if:

- Android keeps turning FGA's Accessibility Service off, or won't let you turn it on for an app installed outside Google Play.
- You don't want to grant screen capture every time you start the service. Android 14 and later ask again each time.
- Your phone is rooted. Shizuku started with root replaces **Use Root for Screenshots** and takes screenshots much faster.

[Chaldea sync](Chaldea-Sync-EN.md) uses Shizuku too. One Shizuku app serves both features.

The [video guide](https://youtu.be/X3xHAr5Lg8Y) shows every step below.

This guide uses [Shizuku-Next](https://github.com/rushiranpise/Shizuku-Next/), a fork of Shizuku. It pairs with wireless debugging by itself and works better on Android 17. The original [Shizuku app](https://shizuku.rikka.app/download/) from Google Play works with FGA too. The [Shizuku guide](https://shizuku.rikka.app/guide/setup/) explains how to set it up.

## Step 1: Install Shizuku-Next

1. If the original Shizuku app is installed, uninstall it. Shizuku-Next replaces it and can't be installed next to it.
2. Open the [latest Shizuku-Next release](https://github.com/rushiranpise/Shizuku-Next/releases/latest).
3. Under **Assets**, tap `shizuku-next.apk` to download it.
4. Open the downloaded file and tap **Install**. If Android asks, allow your browser to install apps.
5. Open Shizuku-Next and tap **Continue**.
6. Choose **Wireless debugging**, or **Root** if your phone is rooted. Tap **Continue**.

   ![How should Shizuku start? Root or Wireless debugging](https://raw.githubusercontent.com/Fate-Grand-Automata/FGA/0fb6f094ba12990ab494734f7ced1f003767df02/wiki/img/shizuku/start-method.png)

7. Tap **Allow** next to each permission:
   - **Notifications**
   - **Battery optimization**: Android asks whether the app may always run in the background. Tap **Allow**.
   - **Pairing service**: Android opens the Accessibility settings. Turn on **Use Shizuku-Next**, tap **Allow** and go back.

   ![Optional permissions: Notifications, Battery optimization, Pairing service](https://raw.githubusercontent.com/Fate-Grand-Automata/FGA/0fb6f094ba12990ab494734f7ced1f003767df02/wiki/img/shizuku/permissions.png)

8. Tap **Done**.

The pairing service lets Shizuku-Next pair with wireless debugging by itself. Without it, you have to enter the pairing code yourself.

## Step 2: Start Shizuku

How you start Shizuku depends on your phone:

- **Rooted:** tap **Start** in Shizuku-Next and allow it in your root manager. Skip to step 3.
- **Android 7 to 10:** you need a computer with `adb`. Follow the [Shizuku guide](https://shizuku.rikka.app/guide/setup/), then skip to step 3.
- **Android 11 or later:** use wireless debugging, as described below.

### Turn on Developer options

1. Open Android's settings and go to **About phone**.
2. Tap **Build number** seven times, until Android says **You are now a developer!**

Can't find **Build number**? Some phones put it in a submenu such as **Software information**. You can also search the settings for it.

### Turn on wireless debugging

Only do this on a Wi-Fi network you trust, like the one at home. On public Wi-Fi, other people could try to control your phone.

1. Open Android's settings and go to **Developer options**. Most phones have it under **System**.
2. In the **Debugging** section, tap the words **Wireless debugging**, not the switch next to them.

   ![Wireless debugging in the Debugging section of Developer options](https://raw.githubusercontent.com/Fate-Grand-Automata/FGA/0fb6f094ba12990ab494734f7ced1f003767df02/wiki/img/shizuku/developer-options.png)

3. Turn on **Use wireless debugging**.
4. Check **Always allow on this network** and tap **Allow**.

   ![Allow wireless debugging on this network?](https://raw.githubusercontent.com/Fate-Grand-Automata/FGA/0fb6f094ba12990ab494734f7ced1f003767df02/wiki/img/shizuku/allow-network.png)

Shizuku-Next now pairs and starts by itself. Its main screen shows **Running**. If it still shows **Stopped**, tap **Start**.

![Shizuku-Next shows Running](https://raw.githubusercontent.com/Fate-Grand-Automata/FGA/0fb6f094ba12990ab494734f7ced1f003767df02/wiki/img/shizuku/running.png)

You don't need to turn on **USB debugging**.

### If wireless debugging doesn't work

Some phones restrict wireless debugging. Shizuku then doesn't start, or it starts but FGA can't tap or take screenshots. Check the setting for your phone. It's in Developer options unless noted:

| Phone | Setting |
|---|---|
| Xiaomi, POCO (MIUI) | Turn on **USB debugging (Security options)**. It's a separate switch from "USB debugging". |
| OPPO, OnePlus (ColorOS) | Turn off **Permission monitoring**. On ColorOS 17 (Android 17), this setting is called **Disable system optimization**: turn it on. |
| Meizu (Flyme) | Turn off **Flyme payment protection**. |
| GrapheneOS | You may have to turn off **Secure app spawning** in Settings → Security. |

## Step 3: Turn it on in FGA

1. Stop the FGA service if it's running.
2. Go to **Options → Advanced** and turn on **Use Shizuku**.
3. Shizuku asks whether FGA may use it. Tap **Always allow** (**Allow all the time** in the original Shizuku app).

   ![Allow FGA to access Shizuku?](https://raw.githubusercontent.com/Fate-Grand-Automata/FGA/0fb6f094ba12990ab494734f7ced1f003767df02/wiki/img/shizuku/allow-fga.png)

4. Open Shizuku-Next's apps tab, the second icon at the bottom. Check that FGA(mod) is turned on. The picture shows the original FGA; FGA(mod) is listed as **FGA(mod)** with the package `io.github.fate_grand_automata.cardcount` for the stable release and `io.github.fate_grand_automata.beta` for a beta.

   ![FGA turned on in Shizuku-Next's apps tab](https://raw.githubusercontent.com/Fate-Grand-Automata/FGA/0fb6f094ba12990ab494734f7ced1f003767df02/wiki/img/shizuku/apps-tab.png)

5. Start the FGA service. It doesn't ask for Accessibility or screen capture anymore.

If the switch doesn't turn on, the message under it says why:

- **Shizuku service is not running. Start it in the Shizuku app first.** Start Shizuku as in step 2.
- **Shizuku permission was denied** Allow FGA(mod) in the Shizuku app, then turn the switch on again.

## After restarting your phone

Without root, Shizuku stops when the phone restarts. Start it again before using FGA:

1. Connect to the same Wi-Fi as before.
2. Turn on **Use wireless debugging** in Developer options.
3. Shizuku-Next starts by itself. If it shows **Stopped**, tap **Start**.

## What changes

- FGA taps, swipes, scrolls, pinches with two fingers and takes screenshots through Shizuku, so the [Weekly mission route](Weekly-Mission-Route-EN.md) works in Shizuku mode too. It uses Shizuku even when **Use Root for Screenshots** is on.
- **Game Server: Auto-detect** asks Shizuku which FGO app is open.
- **Record Screen** works on every Android version.
- **Shizuku mode** at the top of Home means Shizuku is ready. Tap **Shizuku mode: Unavailable** to check the connection and permission again.

## What FGA(mod) can't do through Shizuku yet

- The border of the [game area preview](Game-Area-Preview-EN.md) needs the Accessibility Service.

## Troubleshooting

**"Shizuku is not available"** when starting the service: Shizuku isn't running, or FGA(mod) doesn't have its permission. Open the Shizuku app, start it, and check that FGA(mod) is in its list of authorized apps.

When a script can't use Shizuku as it starts or while it runs, one of two messages appears:

- **"The Shizuku Service isn't running"**: Shizuku stopped. Start the Service in the Shizuku app.
- **"FGA lost its connection to the Shizuku Service"**: Shizuku is running, but its connection to FGA(mod) broke or FGA(mod) doesn't have its permission. Restart the Service in the Shizuku app, check that FGA(mod) is in its list of authorized apps, then try again.

**Shizuku stops on its own:**

- Let Shizuku run in the background, see [dontkillmyapp.com](https://dontkillmyapp.com).
- Leave Developer options and USB debugging on.
- On Android 11 and later, turn on **Disable adb authorization timeout** in Developer options.
- Set **Default USB configuration** in Developer options to **No data transfer**.

For problems with starting Shizuku itself, see the FAQ in the [Shizuku guide](https://shizuku.rikka.app/guide/setup/).

To go back to the Accessibility Service and screen capture, turn the setting off and restart the FGA service.

## Running directly with root (without the Shizuku app)

**Root mode** at the top of Home means FGA has root access. Tap **Root mode: No permission** to check again.

On rooted devices and emulators, you can turn on **Options → Advanced → Use root for control and screenshots** to run the same touch, capture, and foreground-server detection service through root (`RootService`) without installing Shizuku. It is mutually exclusive with **Use Shizuku**, and stopping the FGA service unbinds it and releases every mirror.
