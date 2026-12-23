<p align="center">
  <img src="docs/banner.png" alt="Captain qBit" width="100%" />
</p>

<p align="center">
  Manage your qBittorrent server from your phone.<br>
  <strong>Free and open source. No ads, no tracking, no app account required.</strong>
</p>

<p align="center">
  <a href="https://f-droid.org/packages/dev.acamol.qbit/">
    <img src="https://fdroid.gitlab.io/artwork/badge/get-it-on.png"
         alt="Get it on F-Droid" height="60">
  </a>
</p>

<p align="center">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1_list.png" alt="Torrent list with live transfer status" width="29%">
  &nbsp;
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/4_detail.png" alt="Torrent details and transfer statistics" width="29%">
  &nbsp;
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/6_server.png" alt="Server overview with live transfers and statistics" width="29%">
</p>

Captain qBit is a remote client, not a standalone downloader. It works with
[qBittorrent](https://www.qbittorrent.org/) 4.x and 5.x over HTTP or HTTPS.

## Highlights
- **Monitor transfers:** see live progress and speeds, filter torrents, and customize their cards.
- **Manage your servers:** add magnets or torrent files, select files, and switch between servers.
- **Discover and automate:** search through server plugins and follow RSS feeds with download rules.
- **Stay in control:** use notifications and a home-screen widget, schedule alternate speed limits,
  or switch them with a Quick Settings tile.
- **Make it yours:** choose your theme and language and customize category colors.
- **Protect your setup:** lock the app, encrypt backups, and approve self-signed certificates by
  fingerprint for each server.

## Preview builds

With JDK 21 and the Android SDK configured, build a side-by-side testing app with:

```bash
./gradlew :app:assemblePreview
```

The APK is written to `app/build/outputs/apk/preview/`. It installs as
**Captain qBit Preview** (`dev.acamol.qbit.preview`), with separate app data, so it
does not replace or modify the original app. Existing debug and release builds
are unchanged.

Preview builds use debug signing and include debug tools. To update an existing
Preview installation without losing its data, use the same debug keystore that
signed it previously. Preview runs the code on the branch you build.

## Roadmap

See the [roadmap](docs/ROADMAP.md) for planned work and technical reviews.

## Support

Captain qBit is free and open source. If you find it useful and want to support its
development, you can leave a tip on Ko-fi — entirely optional, and always appreciated.

[![Support me on Ko-fi](https://ko-fi.com/img/githubbutton_sm.svg)](https://ko-fi.com/acamol)

## Translations

Captain qBit is translated via [Weblate](https://hosted.weblate.org/engage/captain-qbit/).
If you'd like to help translate the app into your language, contributions are welcome there.

[![Translation status](https://hosted.weblate.org/widget/captain-qbit/svg-badge.svg)](https://hosted.weblate.org/engage/captain-qbit/)

Thanks to the translators:

- Russian — Andrei Stepanov
- Turkish — Hakan YILMAZ
- Chinese (Simplified and Traditional) — ZcQ

## Credits

Captain qBit has grown into its own project, originally based on
[qBittorrent Manager](https://github.com/Yash-Garg/qBittorrent-Manager). Thanks to Yash Garg and
the project's contributors for their work.

## License

Licensed under the [GNU General Public License v3.0](LICENSE.txt).

- Original work © [Yash Garg](https://github.com/Yash-Garg) and contributors
- Modifications © 2026 Aviad Gafni
