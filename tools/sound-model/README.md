# Offline sound events

The application runs the 521 standard AudioSet event scores of Google's YAMNet. The model also exposes a 1,024-value embedding for drum classification. Inference requires no network access. The same assets are used on Android and iOS.

## Rebuild

Use Python 3.11 in a clean virtual environment. From the project root run

```sh
python -m pip install tensorflow==2.20.0 tf-keras==2.20.1 numpy==2.4.6
python tools/sound-model/build.py --output /tmp/yamnet-review
```

The converter fetches five files pinned in [sources.json](sources.json). For an offline build supply those files in a directory with their original names and pass `--sources /path/to/inputs`. Both paths verify every SHA-256 before importing code or loading weights. Omit --output to write to app/src/main/assets. Review the diff before committing.

The official [YAMNet implementation](https://github.com/tensorflow/models/tree/c14bf9ad91962cf189f9f58db2132c06247fcd53/research/audioset/yamnet) uses the TF Lite compatible frontend. The public [checkpoint](https://storage.googleapis.com/audioset/yamnet.h5) has SHA-256 `13c3308955bbfaef262f175ac9c40e47b134573a93984f009220dd7cc12a1744`. See [license](../../app/src/main/assets/YAMNET-LICENSE.txt) and [notice](../../app/src/main/assets/YAMNET-NOTICE.txt).

The converter checks a 15,600-sample mono input at 16 kHz, the 521 event scores and the 1,024 pooled features against TensorFlow on silence, a sine wave and seeded noise. Absolute and relative tolerances are 0.0001 for scores and 0.0005 for features. The Android package uses these SHA-256 digests.

- sound-events.tflite `ba7895016dfd8bee9dfde9af7bb9eb5343b8a666679eff27406281c3caa2b072`
- sound-events-labels.txt `8e1267a120c1932b7273c0d0e0c5529edbb9a35512b437b1c8982baa59047051`

## Pad assignment

EventTimeline analyzes overlapping windows at 487.5 ms intervals. SoundRules selects a pad family from eligible events. Music windows can use a separate six-way drum projection. AUTO evaluates arrangement hints separately from pad labels.

The application bundles `drum-family.bin` separately from YAMNet. Its SHA-256 is `6c518addb995471e12e47313d7b8fc071447234b6f1d8dbee0ab555330c3ae28`. The file contains a 1,024 by 6 row-major matrix and six biases as little-endian float32 values. Columns represent clap, cymbal, hi-hat, kick, snare and tom. The converter above only rebuilds the two YAMNet files.

## Device checks

Build the app and separate instrumentation APK with `./gradlew :app:assembleDebug :app:assembleDebugAndroidTest`. On an isolated emulator, set ANDROID_SERIAL to that emulator and run

```sh
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w com.moperator.test/com.moperator.SoundEventsTest
```

Look for PASS. The test exercises direct mappings, threshold and invalid input handling, AUTO selection, editing a neighbouring pad, resampling, and the portable inference graph used on iOS against Android LiteRT. The 0.002 absolute score bound allows accumulation order differences in the portable scalar kernels. The selected family must agree. This portable code check does not exercise Apple Accelerate.

For optional recorded examples, obtain [Gogodze Seventies](https://audizer.com/free-drum-kits/gogodze-seventies/) and [Big Rusty](https://audizer.com/free-drum-kits/big-rusty/) from Audizer. The archives credit Karoryfer Samples, CC0 1.0, and include LICENSE.txt. Neither archive belongs in the application. Use the first for exploration and keep the second separate for evaluation. Install SciPy 1.17.1 and NumPy 2.4.6 in the Python 3.11 environment. For each kit use a new local directory outside the checkout.

```sh
python tools/sound-model/corpus.py /path/to/kit.zip /path/to/windows
adb shell run-as com.moperator mkdir -p cache/sound-events-test
COPYFILE_DISABLE=1 tar -cf - -C /path/to/windows . | adb exec-in run-as com.moperator tar -xf - -C cache/sound-events-test
adb shell am instrument -w com.moperator.test/com.moperator.SoundEventsTest
adb exec-out run-as com.moperator cat cache/sound-events-test/results.tsv
```

The optional data use fixed seeds 20261214 and 20261215. cases.json gives input hashes and kit labels for isolated and repeated hits. UNSPECIFIED covers ambiguous sources without a unique target. The test reports top scores and the chosen pad for each window. Review confusions separately for isolated hits, repeats and mixtures. A completed run does not mean every recording was correctly identified. Use groove.wav as the soundtrack for an MP4 and import with SAMPLE → LOAD and AUTO enabled. Check the actual pad labels, scheduled pads, playback, export and reopening separately.
