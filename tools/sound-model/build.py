"""Convert Google's YAMNet checkpoint to a single-window float LiteRT graph."""
import argparse
import csv
import hashlib
import json
import os
from pathlib import Path
import sys
import tempfile
import urllib.request

os.environ.setdefault("TF_CPP_MIN_LOG_LEVEL", "2")
import numpy as np
import tensorflow as tf

HERE = Path(__file__).resolve().parent
ASSETS = HERE.parents[1] / "app/src/main/assets"
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("--sources", type=Path, help="Local directory with all five pinned files")
parser.add_argument("--output", type=Path, default=ASSETS)
args = parser.parse_args()
sources = json.loads((HERE / "sources.json").read_text())
tf.config.threading.set_intra_op_parallelism_threads(2)
tf.config.threading.set_inter_op_parallelism_threads(2)
with tempfile.TemporaryDirectory(prefix="sound-model-") as directory:
    work = Path(directory)
    for name, source in sources.items():
        if args.sources:
            data = (args.sources / name).read_bytes()
        else:
            with urllib.request.urlopen(source["url"], timeout=60) as response:
                data = response.read()
        if hashlib.sha256(data).hexdigest() != source["sha256"]:
            raise ValueError(f"Source checksum changed: {name}")
        print(name, source["sha256"])
        (work / name).write_bytes(data)
    sys.path.insert(0, str(work))
    import params
    import yamnet

    with (work / "yamnet_class_map.csv").open(encoding="utf-8") as f:
        rows = list(csv.DictReader(f))
    if [int(row["index"]) for row in rows] != list(range(521)):
        raise ValueError("Unexpected AudioSet class order")
    labels = "".join(row["display_name"] + "\n" for row in rows).encode("utf-8")

    class Events(tf.Module):
        def __init__(self):
            super().__init__()
            self.model = yamnet.yamnet_frames_model(params.Params(tflite_compatible=True))
            self.model.load_weights(str(work / "yamnet.h5"))

        @tf.function(input_signature=[tf.TensorSpec([15600], tf.float32)])
        def classify(self, waveform):
            return self.model(waveform)[0]

    events = Events()
    tf.saved_model.save(events, str(work / "saved"), signatures=events.classify)
    data = tf.lite.TFLiteConverter.from_saved_model(str(work / "saved")).convert()
    runtime = tf.lite.Interpreter(model_content=data)
    runtime.allocate_tensors()
    inp, = runtime.get_input_details()
    out, = runtime.get_output_details()
    for tensor, shape in [(inp, [15600]), (out, [1, 521])]:
        if tensor["shape"].tolist() != shape or tensor["dtype"] != np.float32:
            raise ValueError(f"Unexpected tensor: {tensor}")
    t = np.arange(15600) / 16000
    for audio in [np.zeros(t.size), 0.4 * np.sin(2 * np.pi * 440 * t),
                  np.random.default_rng(20261214).normal(0, 0.1, t.size)]:
        audio = audio.astype("f4")
        runtime.set_tensor(inp["index"], audio)
        runtime.invoke()
        scores = runtime.get_tensor(out["index"])
        if not ((scores >= 0) & (scores <= 1)).all():
            raise ValueError("Invalid event scores")
        np.testing.assert_allclose(scores, events.classify(audio).numpy(), atol=1e-4, rtol=1e-4)
    args.output.mkdir(parents=True, exist_ok=True)
    for name, content in [("sound-events.tflite", data), ("sound-events-labels.txt", labels)]:
        (args.output / name).write_bytes(content)
        print(name, hashlib.sha256(content).hexdigest())
