<p align="center">
  <img src="docs/banner.png" alt="Captain qBit" width="100%" />
</p>

<p align="center">
  Manage your qBittorrent server from your phone.<br>
  <strong>Free and open source. No ads, no tracking, no account required.</strong>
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

## Highlights
- **Keep track at a glance:** see live progress and speeds, filter your list, and choose which
  details appear on torrent cards.
- **Take control anywhere:** add magnets or torrent files, choose files to download, and manage
  torrents across multiple servers.
- **Discover and automate:** search through your server's plugins and follow RSS feeds with
  auto-download rules.
- **Make it yours:** choose your theme and language, customize category colors, and use
  notifications and a home-screen widget to stay up to date.
- **Keep your setup private:** connect securely, lock the app, and back up your settings and
  servers with encryption.

Captain qBit is a remote client, not a standalone downloader. It works with
[qBittorrent](https://www.qbittorrent.org/) 4.x and 5.x over HTTP or HTTPS, including
self-signed certificates.

See the [F-Droid listing](https://f-droid.org/packages/dev.acamol.qbit/) for the full feature list.

<details>
<summary>Self-signed HTTPS and upgrading from an older version</summary>

Certificates are validated properly (no blanket "trust everything" option, and nothing to
install on your device). The first time you connect to a server whose certificate isn't signed by
a trusted authority, you'll be shown its fingerprint and asked to approve it — once approved,
that certificate is trusted for that server only. Review or clear the pinned certificate later
from that server's settings. Plain HTTP on a LAN and normally-signed HTTPS work without any setup.

If you previously trusted a self-signed server by installing its certificate on your device
(Settings → Security → Install a certificate), you'll need to approve it once more in-app after
upgrading. The app no longer trusts device-installed certificates for HTTPS, only certificates
you've explicitly approved per server.

</details>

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
