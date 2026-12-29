---
hide:
  - navigation
  - toc
---

# FGA(mod) User Manual

This site is the user manual for **FGA(mod)**, a modified edition of [Fate/Grand Automata](https://github.com/Fate-Grand-Automata/FGA) that helps automate *Fate/Grand Order* farming.

- Standard automation uses the Android accessibility service for gestures and works without root.
- Installation requires Android 7 or later on ARM. In-app updates require Android 9 or later. Log collection requires Android 10 or later and, on official JP, root access.
- Log collection stores account summaries and drops on this device. Enabling the [Support list filter](scripts/Support-List-Filter-EN.md) filters the support list response before the game receives it. Requests from the game to the server stay unchanged.

!!! note "Testing scope"
    Testing is limited to the KR (Korean) and JP (Japanese) servers. Behavior on other servers has not been verified.

## Installation

[Latest stable release (GitHub Releases)](https://github.com/puruuun/FGA-Modified/releases/latest)　·　Stable release notes {{stable_notes}}

- Current development betas are private. Older prereleases on GitHub do not track the current test build. Development betas install as a **separate app** (`io.github.fate_grand_automata.beta`). Settings from the stable build are not migrated automatically.
- Do not install APKs downloaded from anywhere other than GitHub Releases and Obtainium.
- See the [Installation Guide](scripts/Installation-EN.md) for installation and initial permissions, [Log Collection Setup](scripts/Log-Collection-Setup-EN.md) to enable log collection, and [Import Original FGA Data](scripts/Original-FGA-Import-EN.md) to migrate from original FGA.

## Guides

[Home and control status](scripts/Home-Controls-EN.md) · [Command start](scripts/Card-Count-Start-EN.md) · [Support list filter](scripts/Support-List-Filter-EN.md)

## Feedback & issues

Please report bugs or feature suggestions on [GitHub Issues](https://github.com/puruuun/FGA-Modified/issues).
