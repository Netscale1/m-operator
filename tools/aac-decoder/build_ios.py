"""Build the AAC/H.264 decoders for iOS: the same pinned FFmpeg as Android, static, plus the C bridge."""
import argparse
import hashlib
from pathlib import Path
import shutil
import subprocess
import tarfile
import urllib.request

parser = argparse.ArgumentParser()
parser.add_argument("--work", type=Path, required=True)
args = parser.parse_args()
root = Path(__file__).resolve().parents[2]
work = args.work.resolve()
work.mkdir(parents=True, exist_ok=True)
archive = work / "ffmpeg-8.0.3.tar.xz"
if not archive.exists():
    urllib.request.urlretrieve("https://ffmpeg.org/releases/ffmpeg-8.0.3.tar.xz", archive)
if hashlib.sha256(archive.read_bytes()).hexdigest() != "6136812ea6d4e68bdba27e33c2a94382711cdf4f8602ffef056ff792bd6f9818":
    raise ValueError("Source checksum mismatch: " + archive.name)
source = work / "ffmpeg-8.0.3"
if not source.exists():
    with tarfile.open(archive) as tar:
        tar.extractall(work, filter="data")
here = Path(__file__).resolve().parent / "ios"
for sdk, target, out in [("iphonesimulator", "arm64-apple-ios18.5-simulator", "iosSimulatorArm64"),
                         ("iphoneos", "arm64-apple-ios18.5", "iosArm64")]:
    sysroot = subprocess.run(["xcrun", "--sdk", sdk, "--show-sdk-path"], capture_output=True, text=True, check=True).stdout.strip()
    cc = subprocess.run(["xcrun", "--sdk", sdk, "--find", "clang"], capture_output=True, text=True, check=True).stdout.strip()
    flags = f"-target {target} -isysroot {sysroot}"
    build = work / ("ios-" + out)
    build.mkdir(exist_ok=True)
    prefix = build / "installed"
    subprocess.run([str(source / "configure"), f"--prefix={prefix}", "--target-os=darwin", "--arch=aarch64",
        "--enable-cross-compile", f"--cc={cc}", f"--sysroot={sysroot}", f"--extra-cflags={flags}",
        f"--extra-ldflags={flags}", "--disable-everything", "--disable-autodetect",
        "--disable-programs", "--disable-doc", "--disable-debug", "--disable-network",
        "--disable-avdevice", "--disable-avfilter", "--disable-avformat", "--disable-swresample",
        "--enable-decoder=aac,h264", "--enable-static", "--disable-shared"], cwd=build, check=True)
    subprocess.run(["make", "-j8"], cwd=build, check=True)
    subprocess.run(["make", "install"], cwd=build, check=True)
    bridge = build / "mo_ffmpeg.o"
    subprocess.run([cc, *flags.split(), "-O2", "-Wall", "-c", "-I" + str(prefix / "include"), str(here / "mo_ffmpeg.c"), "-o", str(bridge)], check=True)
    dest = root / "shared/native" / out
    dest.mkdir(parents=True, exist_ok=True)
    # One archive for cinterop: the bridge plus libavcodec, libavutil and libswscale.
    lib = dest / "libmoperator-ffmpeg.a"
    lib.unlink(missing_ok=True)
    subprocess.run(["libtool", "-static", "-o", str(lib), str(bridge),
        *(str(prefix / "lib" / n) for n in ("libavcodec.a", "libswscale.a", "libavutil.a"))], check=True)
shutil.copyfile(here / "mo_ffmpeg.h", root / "shared/native/mo_ffmpeg.h")
print("Built iOS decoders")
