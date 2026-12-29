<div align="center">

# InstaLoaderApp

### Bulk Instagram media downloader for Android.

Download profiles, posts, reels, stories, highlights and hashtags with a choice of three engines: [`instaloader`](https://github.com/instaloader/instaloader), [`gallery-dl`](https://github.com/mikf/gallery-dl) and [`yt-dlp`](https://github.com/yt-dlp/yt-dlp).

![GitHub release](https://img.shields.io/github/v/release/AzeemIdrisi/InstaLoaderApp)
![GitHub Repo stars](https://img.shields.io/github/stars/AzeemIdrisi/InstaLoaderApp?style=social)
![GitHub all releases](https://img.shields.io/github/downloads/azeemidrisi/instaloaderapp/total)

</div>

## Overview

**InstaLoaderApp** is a Jetpack Compose app that runs the engines on the phone through Chaquopy. Files save to **`Downloads/InstaLoaderApp/`** by default (changeable in Settings → Save location).

> [!TIP]
> Instagram shows only some posts to logged-out visitors. Profiles, stories, highlights and most reels need a login.

---

## Screenshots

<div align="center">

<img width="24%" src="screenshots/1.png" alt="Home with a shared post link and its preview" />
<img width="24%" src="screenshots/2.png" alt="Home in the dark theme" />
<img width="24%" src="screenshots/3.png" alt="Choosing the download engine" />
<img width="24%" src="screenshots/4.png" alt="Choosing the theme and colors" />

Light and dark themes are included. On Android 12 and newer the app can also take its colors from your wallpaper (Settings → Appearance).

</div>

---

## Features

- Profiles, posts, reels, stories, highlights and hashtags; paste a link or share it from Instagram
- Three engines, chosen in Settings and updatable in the app from PyPI (hash-checked, with a way back to the built-in version)
- Download queue and history, with retry, resume and a file view per download
- Pick what to take from a profile: posts, reels, stories, highlights, tagged posts, how many, and since when
- Log in on Instagram's own page (or import a `cookies.txt`); the login is stored encrypted on the phone
- No storage permission needed for the default folder on Android 10 and newer

| Engine | Good for | Login |
| --- | --- | --- |
| Instaloader (default) | Everything | Needed for most content; some public posts work without |
| gallery-dl | Everything | Always needed |
| yt-dlp | Videos from single posts, reels and stories; no photos or profiles | Always for stories, often for the rest |

---

## Installation

[<img src="https://github.com/machiav3lli/oandbackupx/blob/034b226cea5c1b30eb4f6a6f313e4dadcbb0ece4/badge_github.png" alt="Get it on GitHub" height="80">](https://github.com/AzeemIdrisi/InstaLoaderApp/releases/latest)

Requires Android 7.0 or newer. Install the APK. **Notifications** (Android 13+) are asked for after the first download. **All files access** is only needed if you pick your own folder.

> [!IMPORTANT]
> Version 3 is signed with a new key, so it cannot install over version 2. Uninstall version 2 first. Its settings and login are removed, but the files you downloaded stay on your phone.

---

## Usage

| Input | Example | Output folder |
| --- | --- | --- |
| Username | `instagram` | `Downloads/InstaLoaderApp/instagram/` |
| Post, reel, story or highlight link | `https://www.instagram.com/p/…` | `Downloads/InstaLoaderApp/<account>/` |
| Hashtag | `#travel` | `Downloads/InstaLoaderApp/#travel/` |

You can also save everything in one folder, without a folder per account.

1. Paste a link, or type a username or #hashtag, then tap **Download**.
2. Or tap Share on a post in Instagram and choose InstaLoaderApp.

> [!WARNING]
> Large profiles can take a long time. Instagram may restrict accounts used for automated downloading — use a secondary account at your own risk if you log in.

---

## Build from source

```
git clone https://github.com/AzeemIdrisi/InstaLoaderApp.git
cd InstaLoaderApp
```

Set `sdk.dir` in `local.properties`, then:

```
./gradlew installDebug
```

Requires JDK 17, the Android SDK and Python 3.15 for Chaquopy. If `python3.15` is not on your PATH, set `chaquopy.buildPython` in `local.properties`.

```
./gradlew test pythonUnitTest lintDebug
```

### Releasing

Set `versionName` and raise `versionCode` in `app/build.gradle.kts`, then push a matching tag, such as `v3.0.0`. The Release workflow builds the signed APK and attaches it to a draft release, ready to review and publish.

It needs two repository secrets: `RELEASE_KEYSTORE_BASE64` (the keystore file, base64 encoded, with the key alias `instaloader`) and `RELEASE_KEYSTORE_PASSWORD` (used for both the keystore and the key).

---

## Disclaimer

Use responsibly. Download only content you may access. The developer is not responsible for misuse. Your Instagram login is stored encrypted on your phone and used only to connect to Instagram.

Licensed under [GPL-3.0](LICENSE). Contributions welcome via pull request.

---

## Developer

<a href="https://github.com/azeemidrisi/">
 <img width="150px" src="https://github.com/AzeemIdrisi/PhoneSploit-Pro/assets/112647789/a5fa646c-93a2-460f-bcb7-528fedb147e9" />
</a>

**Azeem Idrisi** - [@AzeemIdrisi](https://github.com/azeemidrisi/)

### Contributors

Special thanks to all the contributors :

[@noobshubham](https://github.com/noobshubham/)

[@PuruSinghvi](https://github.com/PuruSinghvi)

<a href="https://paypal.me/AzeemIdrisi" target="_blank"><img src="https://github.com/AzeemIdrisi/AzeemIdrisi/blob/main/docs/paypal-button-blue.png" alt="PayPal" width="147"></a>
<a href="https://www.buymeacoffee.com/AzeemIdrisi" target="_blank"><img src="https://github.com/AzeemIdrisi/AzeemIdrisi/blob/main/docs/default-yellow.png" alt="Buy Me A Coffee" width="200"></a>

<hr>

Copyright © 2026 Azeem Idrisi ([github.com/AzeemIdrisi](https://github.com/AzeemIdrisi))
