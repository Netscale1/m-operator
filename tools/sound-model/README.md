# Offline sound events

The application runs the 521 standard AudioSet event scores of Google's YAMNet. Only the waveform input and the event scores are exported. Inference requires no network access. The same assets are used on Android and iOS.

## Rebuild

Use Python 3.11 in a clean virtual environment. From the project root run

```sh
python -m pip install tensorflow==2.20.0 tf-keras==2.20.1 numpy==2.4.6
python tools/sound-model/build.py --output /tmp/yamnet-review
```

The converter fetches five files pinned in [sources.json](sources.json). For an offline build supply those files in a directory with their original names and pass `--sources /path/to/inputs`. Both paths verify every SHA-256 before importing code or loading weights. Omit --output to write to app/src/main/assets. Review the diff before committing.

The official [YAMNet implementation](https://github.com/tensorflow/models/tree/c14bf9ad91962cf189f9f58db2132c06247fcd53/research/audioset/yamnet) uses the TF Lite compatible frontend. The public [checkpoint](https://storage.googleapis.com/audioset/yamnet.h5) has SHA-256 `13c3308955bbfaef262f175ac9c40e47b134573a93984f009220dd7cc12a1744`. See [license](../../app/src/main/assets/YAMNET-LICENSE.txt) and [notice](../../app/src/main/assets/YAMNET-NOTICE.txt).

The converter checks ordered labels, one float32 input of 15,600 mono samples at 16 kHz, one float32 output of shape [1, 521] and all scores on silence, a sine wave and seeded noise against TensorFlow. The 1e-4 absolute and relative tolerances allow float kernel rounding. Two conversions on macOS arm64 with the versions above produced these SHA-256 digests. Other toolchains may change serialization.

- sound-events.tflite `b70bb939c704b542c6c6e3342a45a906ba251e3ca3a46a38ebe90090a3ea2d84`
- sound-events-labels.txt `8e1267a120c1932b7273c0d0e0c5529edbb9a35512b437b1c8982baa59047051`

## Independence

Keep the public checkpoint, frontend and vocabulary together. Do not fit or import extra predictors. Use only independently labeled, rights-cleared examples for evaluation and document their origin. Review the score-to-pad policy separately from the graph. Changes must preserve the stable saved names and be checked through import, AUTO and reopening a project.

## From events to pads

Scores are independent sigmoid outputs. The shared policy in SoundRules.kt requires a score of at least 0.05 and one fifth of the leading score to choose a detail. This is a conservative heuristic for ignoring a long tail of weak secondary events while allowing a child of Music or Drum to win. It is not a calibrated probability of correctness. A leading Silence or a weak window yields UNKNOWN. A strong music parent without percussion or a supported detail yields INSTRUMENT.

| AudioSet evidence | Pad | AUTO role in drum mode |
| --- | --- | --- |
| Bass drum | KICK | Kick |
| Snare drum or Rimshot | SNARE | Snare |
| Cymbal | CYMBAL | Hat |
| Hi-hat | HIHAT | Hat |
| Clapping or Finger snapping | CLAP | Percussion |
| Maraca, Rattle (instrument) or Tambourine | SHAKER or TAMBOURINE | Hat |
| Generic drums, drum roll, timpani, tabla or wood block | PERCUSSION | Percussion |

Hi-hat is more specific than Cymbal. When Cymbal leads, the hi-hat score must reach 0.05 and half the cymbal score to select the narrower class. Below seven tenths of the cymbal score, also require a Percussion score of at least two fifths or a Drum score of at least one twentieth of the cymbal score. Otherwise keep CYMBAL. These relative margins guard against weak secondary scores. They cannot distinguish all open hats from sustained cymbals. There is no dedicated tom class in this vocabulary. Existing TOM assignments still load. Do not interpret the generic percussion pad as a tom determination.

A 15,600-sample input covers 975 ms including the frontend's analysis margin. The app keeps a 487.5 ms context hop and band-limits the classifier input before decimation. For a rhythmic context only, each pad spanning 40 to 487.5 ms receives one more inference. That window contains copies of the pad spaced by the greater of 250 ms and the pad length. The 40 ms lower bound avoids repeating tiny cut fragments. The upper bound avoids replacing longer context. An isolated result outside the rhythmic set retains only a broad percussion assignment. This can still confuse simultaneous hits or emphasize repeated textures. It changes neither cut positions nor audio sent to playback. The original slice label is saved through the existing metadata. Trimming a pad uses the existing context lookup for that pad.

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
