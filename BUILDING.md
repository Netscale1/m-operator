# M-Operator 2.5.6 for Android

Create a beat from a short video, arrange patterns and export a video. Audio event recognition runs offline using the 521 standard YAMNet classes. Short sounds, overlapping hits and cymbals can be misidentified. Listen to the assigned pads before exporting.

## Build the app

Install JDK 21, Android SDK Platform 37 and Android Build Tools 37.0.0. Set ANDROID_HOME to the SDK directory. Open a terminal in this directory on macOS or Linux.

```sh
./gradlew :app:assembleRelease
```

On Windows use gradlew.bat. A new Gradle installation needs network access to download the wrapper distribution, plugins and dependencies. A populated cache also works with --offline. The default release build is unsigned. Find it under app/build/outputs/apk/release. Use a debug build on a separate test device for development. An APK signed with your own key cannot update the official installation in place.

## Source and build inputs

This snapshot contains Android and shared source, tests, build scripts, the Gradle wrapper, bundled native inputs, YAMNet and its conversion tools. This guide replaces the repository overview. Four precompiled iOS static libraries are omitted. iOS source is included for reference. This distribution targets Android.

For native builds extract mobile-operator-2.5.6-multimedia-sources.tar.gz separately. Use BUILDING-NATIVE.txt and SOURCE-SHA256SUMS.txt in that archive. The native scripts place rebuilt libraries in the extracted multimedia tree. Copy the resulting app/src/main/jniLibs directories into a working copy of this project before building.

The shipped model can be used without running Python. The [conversion instructions](tools/sound-model/README.md) include the upstream checkpoint, software versions and checksums. The optional acoustic kits mentioned there are separate test inputs. Neither is required to build the app.

## License and notices

M-Operator source is licensed under the [GNU General Public License, version 3](LICENSE). Third-party components retain their own licenses. See the [audio decoder](app/src/main/assets/FFMPEG-NOTICE.txt), [video encoder](app/src/main/assets/VIDEO-ENCODER-NOTICE.txt) and [YAMNet](app/src/main/assets/YAMNET-NOTICE.txt) notices. In the app, open FILE → LICENSES.
