<p align="center">
  <img src="docs/images/app-icon.svg" width="96" height="96" alt="M-Operator app icon">
</p>

<h1 align="center">M-Operator</h1>

M-Operator is an open-source sampler for Android and iOS, written in Kotlin Multiplatform with Compose. The two apps share almost all of their code. Turn a short video into playable pads, arrange a beat, and export a video. Sound classification runs offline using standard YAMNet.

**[Download M-Operator for Android](https://github.com/Netscale1/m-operator/releases/tag/v2.5.10)**. Requires Android 10 or later. If you already have a previous version of the app installed, simply install the update over it to keep your projects.

**iOS:** requires iOS 18.5 or later. Releases contain only the Android APK, so build the iOS app on a Mac with Xcode as described in the [build instructions](BUILDING.md#build-the-ios-app).

## Screenshots

<p align="center">
  <img src="docs/images/video-and-pads.jpg" width="220" alt="The waveform preview and 16 sampled pads with automatically assigned pictograms">
  <img src="docs/images/patterns.jpg" width="220" alt="Pattern sequencer with numbered pattern slots">
  <img src="docs/images/mixer.jpg" width="220" alt="Four-track mixer above the playable pads">
</p>

Captured after importing clips made from recorded acoustic instruments: the pads in M-Operator 2.5.8, the pattern sequencer and mixer in 2.5.5. Audio sources: [VSCO 2 Community Edition](https://versilian-studios.com/vsco-community/), [Gogodze Phu Vol II](https://shop.karoryfer.com/pages/free-gogodze-phu-vol-ii), and [Big Rusty Drums](https://shop.karoryfer.com/pages/free-big-rusty-drums) (CC0).

## Build and license

See [build instructions](BUILDING.md), the [GPLv3 license](LICENSE), and [third-party notices](NOTICES.txt). The release also includes the corresponding FFmpeg and x264 sources and build scripts.

M-Operator is an independent project inspired by [Pocket Operator for Pixel](https://teenage.engineering/designs/popixel). It is not affiliated with or endorsed by Google or Teenage Engineering.
