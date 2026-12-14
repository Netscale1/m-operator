"""Build the AAC/video decoders and JNI bridge from pinned, unmodified FFmpeg sources."""
import argparse
import hashlib
from pathlib import Path
import platform
import shutil
import subprocess
import tarfile
import urllib.request

parser = argparse.ArgumentParser()
parser.add_argument("--ndk", type=Path, required=True)
parser.add_argument("--work", type=Path, required=True)
parser.add_argument("--abi", action="append", choices=["arm64-v8a", "armeabi-v7a", "x86", "x86_64"])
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
host = "darwin-x86_64" if platform.system() == "Darwin" else "linux-x86_64"
toolchain = args.ndk.resolve() / "toolchains/llvm/prebuilt" / host / "bin"
targets = {"arm64-v8a": ("aarch64", "aarch64-linux-android"),
           "armeabi-v7a": ("arm", "armv7a-linux-androideabi"),
           "x86": ("x86", "i686-linux-android"), "x86_64": ("x86_64", "x86_64-linux-android")}
for abi in args.abi or targets:
    arch, triple = targets[abi]
    build = work / abi
    build.mkdir(exist_ok=True)
    prefix = build / "installed"
    cc = str(toolchain / f"{triple}29-clang")
    subprocess.run([str(source / "configure"), f"--prefix={prefix}", "--target-os=android",
        f"--arch={arch}", "--enable-cross-compile", f"--cc={cc}",
        f"--ar={toolchain / 'llvm-ar'}", f"--ranlib={toolchain / 'llvm-ranlib'}",
        f"--strip={toolchain / 'llvm-strip'}", "--disable-everything", "--disable-autodetect",
        "--disable-programs", "--disable-doc", "--disable-debug", "--disable-network",
        "--disable-avdevice", "--disable-avfilter", "--disable-avformat", "--disable-swresample",
        "--disable-x86asm", "--enable-decoder=aac,h264", "--enable-shared",
        "--disable-static", "--extra-cflags=-fPIC", "--extra-ldflags=-Wl,-z,max-page-size=16384"] +
        (["--disable-inline-asm"] if arch == "x86" else []),
        cwd=build, check=True)
    subprocess.run(["make", "-j4"], cwd=build, check=True)
    subprocess.run(["make", "install"], cwd=build, check=True)
    dest = root / "app/src/main/jniLibs" / abi
    dest.mkdir(parents=True, exist_ok=True)
    for name in ("libavcodec.so", "libavutil.so", "libswscale.so"):
        shutil.copyfile(prefix / "lib" / name, dest / name)
    subprocess.run([cc, "-shared", "-fPIC", "-O2", "-Wall", "-Wextra", "-Wno-unused-parameter",
        "-Wl,-z,max-page-size=16384", "-Wl,-z,defs", "-I" + str(prefix / "include"),
        str(Path(__file__).with_name("bridge.c")), "-L" + str(prefix / "lib"), "-lavcodec", "-lavutil", "-lswscale",
        "-o", str(dest / "libmoperator-aac.so")], check=True)
    subprocess.run([str(toolchain / "llvm-strip"), "--strip-unneeded", *map(str, dest.glob("*.so"))], check=True)
    assert all(path.read_bytes()[:4] == b"\x7fELF" for path in dest.glob("*.so"))
shutil.copyfile(source / "COPYING.LGPLv2.1", root / "app/src/main/assets/FFMPEG-LICENSE.txt")
print("Built AAC/video decoders:", args.abi or list(targets))
