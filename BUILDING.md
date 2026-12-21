# M-Operator 2.5.10

Create a beat from a short video, arrange patterns and export a video. Audio event recognition runs offline using the 521 standard YAMNet classes. Short sounds, overlapping hits and cymbals can be misidentified. Listen to the assigned pads before exporting.

## Build the Android app

Install JDK 21, Android SDK Platform 37 and Android Build Tools 37.0.0. Set ANDROID_HOME to the SDK directory. Open a terminal in this directory on macOS or Linux.

```sh
./gradlew :app:assembleRelease
```

On Windows use gradlew.bat. A new Gradle installation needs network access to download the wrapper distribution, plugins and dependencies. A populated cache also works with --offline. The default release build is unsigned. Find it under app/build/outputs/apk/release. Use a debug build on a separate test device for development. An APK signed with your own key cannot update the official installation in place.

## Build the iOS app

The iOS app uses the same shared code as Android. Releases contain only the Android APK, so build the iOS app yourself on macOS. Install Xcode with the iOS and iOS Simulator SDKs, Python 3.12 or later and the Android tools listed above. Gradle needs the Android SDK to configure the shared module.

The repository does not include the four iOS static libraries for the FFmpeg decoders and the export encoder. Build them first:

```sh
python3 tools/aac-decoder/build_ios.py --work ../m-operator-ios-work/aac
python3 tools/video-encoder/build_ios.py --work ../m-operator-ios-work/video
```

The scripts download the pinned FFmpeg and x264 sources and verify their checksums. To build offline, first copy the matching archives from the upstream directory of mobile-operator-2.5.10-multimedia-sources.tar.gz into those work directories. The libraries are written to shared/native/iosArm64 and shared/native/iosSimulatorArm64.

Then open iosApp/iosApp.xcodeproj in Xcode and run the iosApp scheme, or build for the simulator from a terminal:

```sh
sh iosApp/build.sh
```

The script targets the iPhone 17 Pro simulator by default. Pass a simulator ID to use another one. To run the app on a device, select your own signing team in Xcode. The iOS app statically links FFmpeg. If you distribute it, follow the LGPL notes in [tools/aac-decoder/README.md](tools/aac-decoder/README.md).

## Source and build inputs

This snapshot contains the complete Android, iOS and shared source, tests, build scripts, the Gradle wrapper, bundled native inputs, YAMNet and its conversion tools. This guide replaces the repository overview. The four precompiled iOS static libraries are not included. Build them as described above.

For Android native builds extract mobile-operator-2.5.10-multimedia-sources.tar.gz separately. Use BUILDING-NATIVE.txt and SOURCE-SHA256SUMS.txt in that archive. The native scripts place rebuilt libraries in the extracted multimedia tree. Copy the resulting app/src/main/jniLibs directories into a working copy of this project before building.

The shipped model can be used without running Python. The [conversion instructions](tools/sound-model/README.md) include the upstream checkpoint, software versions and checksums. The optional acoustic kits mentioned there are separate test inputs. Neither is required to build the app.

## License and notices

M-Operator source is licensed under the [GNU General Public License, version 3](LICENSE). Third-party components retain their own licenses. See the [audio decoder](app/src/main/assets/FFMPEG-NOTICE.txt), [video encoder](app/src/main/assets/VIDEO-ENCODER-NOTICE.txt) and [YAMNet](app/src/main/assets/YAMNET-NOTICE.txt) notices. In the app, open FILE → LICENSES.
