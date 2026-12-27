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

<img height="600px" src="screenshots/1.png" />
<img height="600px" src="screenshots/2.png" />
<img height="600px" src="screenshots/3.png" />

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
| Instaloader (default) | Everything | Needed for most content |
| gallery-dl | Everything | Always needed |
| yt-dlp | Videos from posts, reels and stories | Needed for most content |

---

## Installation

[<img src="https://github.com/machiav3lli/oandbackupx/blob/034b226cea5c1b30eb4f6a6f313e4dadcbb0ece4/badge_github.png" alt="Get it on GitHub" height="80">](https://github.com/AzeemIdrisi/InstaLoaderApp/releases/latest)

Install the APK. **Notifications** (Android 13+) are asked for after the first download. **All files access** is only needed if you pick your own folder.

---

## Usage

| Input           | Example                     | Output folder                             |
| --------------- | --------------------------- | ----------------------------------------- |
| Username        | `instagram`                 | `Downloads/InstaLoaderApp/<username>/`    |
| Post / reel URL | `https://instagram.com/p/…` | `Downloads/InstaLoaderApp/posts/`         |
| Hashtag         | `#travel`                   | `Downloads/InstaLoaderApp/hashtag_<tag>/` |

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

---

## Disclaimer

Use responsibly. Download only content you may access. The developer is not responsible for misuse. Credentials never leave your device.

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
