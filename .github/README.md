<div align="center">

  <img src="../app/src/fullRelease/res/drawable-nodpi/tv_banner.png" alt="Encore" width="560" />

  <p>A personal, unofficial fork of <a href="https://github.com/NuvioMedia/NuvioTV">NuvioTV</a> for Android TV.</p>

  [Download Encore](https://github.com/streme-audio/NuvioTV/releases/latest) · [What is different](../FORK.md) · [Official Nuvio](https://nuvio.tv)

</div>

> [!IMPORTANT]
> Encore is not made, endorsed or supported by the Nuvio team. Please do not report its problems to them. If you are looking for Nuvio itself, get it from [nuvio.tv](https://nuvio.tv).

## What Encore changes

Encore is the latest stable Nuvio with a few changes on top:

- **Ratings in Continue Watching:** the MDBList ratings you chose also appear at the top of Home for the title you are watching.
- **Rewatching in Continue Watching:** finish an episode of a show you have already seen completely, and the next one appears, also with "Up Next From Furthest Episode" on. Works with Nuvio Sync as progress source.
- **Trakt sign-in:** uses Trakt's new sign-in address and needs no client secret.
- **Its own app:** installs beside Nuvio, with its own name, logo and updates.

[FORK.md](../FORK.md) describes each change, why it exists and when it can be dropped.

## Install

Download the APK from the [latest release](https://github.com/streme-audio/NuvioTV/releases/latest) and install it on your Android TV device. It is built for 64-bit ARM (`arm64-v8a`) only. After that, Encore offers new versions itself.

New stable Nuvio releases are merged, tested, built and reviewed automatically by GitHub Actions.

## Credits and license

Almost everything here is the work of [NuvioMedia and the NuvioTV contributors](https://github.com/NuvioMedia/NuvioTV). The Trakt sign-in is based on work by antgash in [NuvioTVbeacon](https://github.com/antgash/NuvioTVbeacon). The Encore logo is based on Nuvio's.

Encore uses Trakt but is not endorsed or certified by Trakt.

Licensed under the [GNU General Public License v3.0](../LICENSE), like Nuvio.
