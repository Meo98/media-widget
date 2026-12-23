<img src="docs/img/icon.svg" alt="" width="96" align="right">

# Media Widget

[![Latest release](https://img.shields.io/github/v/release/Meo98/media-widget)](https://github.com/Meo98/media-widget/releases/latest)
[![Downloads](https://img.shields.io/github/downloads/Meo98/media-widget/total)](https://github.com/Meo98/media-widget/releases)
[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](LICENSE)
[![Android 12+](https://img.shields.io/badge/Android-12%2B-brightgreen.svg)](#requirements)

A home screen widget that shows and controls whatever is playing on your phone,
in **any media app**: Spotify, Tidal, YouTube Music, Pocket Casts, audiobooks, VLC,
KDE Connect and everything else that registers a media session.

No account, no ads, no internet permission. *[Deutsch](README.de.md)*

<p align="center">
  <img src="docs/img/sizes.png" alt="The widget in six sizes, from a one-row bar to a large card" width="900">
</p>

## Features

- **Works with every media app.** The widget reads Android's media sessions, so it
  needs no per-app integration.
- **Remembers what you listened to.** Close the app and the widget keeps title and
  cover. Press play and it starts the app again.
- **Any size.** Pick bar, card or large in the widget picker, then resize freely.
  The layout follows, and the cover stays square.
- **App switcher.** Icons show your running and recent media apps. Tap one to make
  the widget control that app.
- **Call apps stay out.** Teams, Meet, Zoom and the phone app open a media session
  during calls. The widget ignores them, and you decide per app what may appear.
- **App actions.** Like, shuffle, repeat, skip 30 s and other actions an app offers
  appear as extra buttons.
- **Feels like a system app.** The settings follow your phone's own look. The APK is
  under 7 MB and uses no third-party UI libraries.
- **English, German, French, Spanish and Italian.**

## Styles

Choose a default style and override it per widget.

| Style | Looks like |
| --- | --- |
| Material You | Pixel: colours taken from your wallpaper |
| OxygenOS | OnePlus and OPPO system widgets, orange accent |
| One UI | Samsung, blue accent |
| HyperOS | Xiaomi, blue accent |
| Nothing OS | Monochrome with a red accent |
| Glass | Blurred cover behind a translucent panel |
| AMOLED | Pure black, square corners |

The vendor styles follow light and dark mode. If none fits, **make your own**: the
style editor has a live preview and lets you set colours, background opacity,
corner radius and the blurred backdrop. *Preview all sizes* in the app shows your
style in twelve sizes at once.

## Install

**[Download the latest APK](https://github.com/Meo98/media-widget/releases/latest)** and open it on your phone.

To get updates automatically, install
[Obtainium](https://github.com/ImranR98/Obtainium) and tap this button on your phone.
Obtainium then updates Media Widget in place, your widgets and settings stay.

[<img src="https://raw.githubusercontent.com/ImranR98/Obtainium/main/assets/graphics/badge_obtainium.png" alt="Get it on Obtainium" height="54">](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/Meo98/media-widget)

Or add `https://github.com/Meo98/media-widget` in Obtainium by hand.

## Setup

1. Open **Media Widget** and tap **Notification access**.
2. Enable **Media Widget Listener** in the list.
3. Long-press your home screen, choose **Widgets** and place **Media Widget**.

### Why notification access?

Android only lets an app see other apps' media sessions if it holds notification
access. There is no narrower permission. The widget's listener reads no
notifications ([see for yourself](app/src/main/kotlin/com/meo/mediawidget/NotifListener.kt)),
and the app has no internet permission, so nothing can leave your phone.

## Requirements

- Android 12 or newer
- A media app that registers a `MediaSession` (practically all of them do)

## Good to know

- **Resuming a closed app** depends on that app. The widget asks the app's media
  service to continue, then sends it a play command. Apps that accept neither
  (Google Play Books, for example) are opened instead.
- **The progress bar** updates when the track or play state changes, not every
  second. Widgets are not allowed to redraw continuously.

## Support

Media Widget is free and stays free, without ads or tracking. If you like it and
want to say thanks:

- **Once:** [paypal.me/meo98](https://paypal.me/meo98), any amount
- **Regularly:** [Liberapay](https://liberapay.com/Meo98/donate)

[<img src="https://liberapay.com/assets/widgets/donate.svg" alt="Donate using Liberapay" height="30">](https://liberapay.com/Meo98/donate)

## Contributing

Bug reports, ideas and pull requests are welcome, see
[CONTRIBUTING.md](CONTRIBUTING.md). Good first contributions:

- **A style for your phone's skin.** A style is one entry in
  [`Theme.kt`](app/src/main/kotlin/com/meo/mediawidget/Theme.kt): colours and a
  corner radius.
- **A translation.** Copy `app/src/main/res/values/strings.xml` to `values-<lang>/`.
- **A call app that still shows up.** Add its package name to
  [`SessionFilter.kt`](app/src/main/kotlin/com/meo/mediawidget/SessionFilter.kt).

Thanks to [BitGeeker](https://github.com/BitGeeker) for Sonos support, the
larger app switcher and the off-main-thread rendering in 0.5.0.

## Build

```bash
./gradlew assembleDebug        # APK in app/build/outputs/apk/debug/
./gradlew testDebugUnitTest    # unit tests
```

You need JDK 17 and the Android SDK (platform 35). Debug builds install next to the
release as *Media Widget Debug*.

## How it works

- `NotifListener` holds the notification access and hosts `MediaSessionTracker`,
  which listens for session and playback changes and redraws the widgets.
- `SessionFilter` separates media from calls; `SourcePicker` decides which app a
  widget shows. Both are plain functions with unit tests.
- `MediaMemory` stores the last title and cover per app in private app storage.
- `Resumer` restarts a closed app without opening a window.
- `MediaWidgetProvider` picks one of five layouts from the widget's size
  (`Bucket`) and fills it; `Theme` colours it. Widgets are `RemoteViews` only,
  the layouts are generated by `tools/gen_layouts.py`.

Platform and launcher quirks found along the way are in
[docs/launcher-quirks.md](docs/launcher-quirks.md).

## License

MIT, see [LICENSE](LICENSE).
