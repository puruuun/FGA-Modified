# FGA(mod)

[![Main CI](https://github.com/puruuun/FGA-Modified/actions/workflows/main-ci.yml/badge.svg?event=pull_request)](https://github.com/puruuun/FGA-Modified/actions/workflows/main-ci.yml?query=event%3Apull_request)

[한국어](README.md) | [English](README.en.md) | [日本語](README.ja.md)

**Testing is limited to the KR (Korean) and JP (Japanese) servers. Behavior on other servers has not been verified.**

A modified version of [Fate/Grand Automata (FGA)](https://github.com/Fate-Grand-Automata/FGA), maintained separately from the official upstream distribution.

## Download and updates

- [Latest APK](https://github.com/puruuun/FGA-Modified/releases/latest)
- [Release notes (Korean)](wiki/releases/1.8.7-KR.md)
- [Add to Obtainium](https://apps.obtainium.imranr.dev/redirect?r=obtainium%3A%2F%2Fapp%2F%257B%2522id%2522%253A%2522io.github.fate_grand_automata.cardcount%2522%252C%2522url%2522%253A%2522https%253A%252F%252Fgithub.com%252Fpuruuun%252FFGA-Modified%2522%252C%2522author%2522%253A%2522puruuun%2522%252C%2522name%2522%253A%2522FGA%2528mod%2529%2522%252C%2522additionalSettings%2522%253A%2522%257B%255C%2522includePrereleases%255C%2522%253Afalse%252C%255C%2522apkFilterRegEx%255C%2522%253A%255C%2522%255EFGA-mod-.%252A-arm%255C%255C%255C%255C.apk%2524%255C%2522%257D%2522%257D)
- [Details](wiki/scripts/Modified-Features-EN.md#installation)

Supports Android 7+ ARM devices (arm64-v8a / armeabi-v7a). Existing modified builds can be updated in place.

Install source: do not install APKs from anywhere other than GitHub Releases and Obtainium.

## Added and modified features

| Category | Highlights |
|---|---|
| **[Log collection and account management](docs/features/logs.en.md)** | Account dashboard, battle log, friend manager and Chaldea sync |
| **[Auto Skill, farming and upgrades](docs/features/automation.en.md)** | Card-based command branches, support selection and CE auto-enhance |
| **[Convenience features](docs/features/tools.en.md)** | Automatic updates, event walkthroughs, widgets and script management |

See the [full guide](wiki/scripts/Modified-Features-EN.md) and the [manual site](https://puruuun.github.io/FGA-Modified/en/) for setup and behavior.

## Support

If FGA(mod) helps you, you can leave a tip on [Ko-fi](https://ko-fi.com/puruuun).

<a href="https://ko-fi.com/puruuun"><img height="36" src="https://storage.ko-fi.com/cdn/kofi2.png?v=6" alt="Buy Me a Coffee at ko-fi.com"></a>

## Upstream and license

[Upstream repository](https://github.com/Fate-Grand-Automata/FGA) · [Original documentation](https://github.com/Fate-Grand-Automata/FGA/wiki) · [MIT license](LICENSE)

Based on official FGA v3094 ([source commit](https://github.com/Fate-Grand-Automata/FGA/commit/972ff4c3469a2122da49054bb7210c29f15aa994)). Upstream copyright notices are retained. Additions and changes are Copyright (c) 2026 puruuun and are distributed under the same MIT license.

Credit: the conversion rules behind "Chaldea command import" follow the logic of [Unic31/fgo-converter](https://github.com/Unic31/fgo-converter) (commit `c4b6571`), ported to Kotlin.
