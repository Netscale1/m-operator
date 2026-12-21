# AAC and H.264 decoders

Android AAC decoders may return only 16-bit PCM even when float is requested. Quiet quantization errors can change sound classification near its confidence boundary. This decoder uses FFmpeg’s float AAC implementation, with Android MediaExtractor handling the container. Other audio formats continue through MediaCodec.

The bridge returns interleaved float channels. Analysis uses the first channel with bounded gain for quiet inputs; playback retains the mono mix. Both follow the container duration after encoder delay, including clips shorter than half a second. Before decoding, AAC is primed through the first positive timestamp, flushed, and restarted at the first nonnegative packet. Flushing retains the noise-synthesis state. This preserves deterministic noise synthesis across the restart. The first pass supplies the sound that the restart would lose, so playback begins at media time zero. Analysis begins later, by the priming length, because its thresholds are tuned for that start; slice positions are moved back to the playback clock.

H.264 imports also use this decoder, with MediaExtractor supplying the container packets. Bilinear scaling to limited-range YUV followed by RGB conversion through libswscale preserves the rounding used by the video effects. Android bitmap conversion can move colours across an effect threshold. Rotation is applied after scaling; other video codecs retain the platform path. When the container has no frame count, decoded timestamps select the nearest frame at the existing playback rate, including variable-rate input. Compressed packets use a reusable direct buffer. Saved clips keep their existing frame format.

The four decoder libraries in each `app/src/main/jniLibs` ABI directory are built from unmodified FFmpeg 8.0.3 and this directory’s JNI bridge. AAC and H.264 decoding, libavcodec, libavutil, and libswscale are enabled; network, encoding, other decoders, and GPL/nonfree features are disabled. Libraries use 16 KiB ELF page alignment and Android API 29.

Source: https://ffmpeg.org/releases/ffmpeg-8.0.3.tar.xz
SHA-256: `6136812ea6d4e68bdba27e33c2a94382711cdf4f8602ffef056ff792bd6f9818`
The initial download was verified against the FFmpeg release PGP signature and fingerprint `FCF986EA15E6E293A5644F10B4322F04D67658D8`. Rebuilds verify the pinned SHA-256.

```sh
python3 tools/aac-decoder/build.py --ndk /path/to/android-ndk-r29 --work /path/to/build-cache
```

FFmpeg is dynamically linked under LGPL 2.1 or later. Its license is bundled in the APK and accessible under FILE → LICENSES. When distributing an APK, provide the exact source tarball above alongside it, plus these build instructions and bridge source. Keep the shared libraries replaceable; do not prohibit reverse engineering for debugging modified versions of these libraries. FFmpeg source is unmodified.

## iOS

`ios/mo_ffmpeg.c` is the same bridge as a plain C API. `build_ios.py` builds it with the same FFmpeg configuration as static libraries for the device and the simulator. Output goes to `shared/native/<target>/libmoperator-ffmpeg.a`, and the shared module links it through cinterop (`shared/src/nativeInterop/cinterop/ffmpeg.def`). The iOS importer demuxes MP4 with `Mp4.kt` to handle timestamps, durations, encoder delay, padding and Annex B packets.

```sh
python3 tools/aac-decoder/build_ios.py --work /path/to/build-cache
```

iOS apps cannot load replaceable shared libraries, so FFmpeg is linked statically there. LGPL 2.1 then also requires offering the app's object files (or the Kotlin framework plus the build steps) so a user can relink against a modified FFmpeg. Provide them along with the source tarball whenever the iOS app is distributed.
