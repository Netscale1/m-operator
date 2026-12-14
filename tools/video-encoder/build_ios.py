"""Build the export encoder for iOS from the same pinned x264 and FFmpeg sources and configuration as Android.

The decoders (tools/aac-decoder) link a newer FFmpeg statically into the same app, so the encoder is
partially linked into one object that exports only mo_export_*; its FFmpeg symbols stay private
(-fno-common, as the NDK compiler defaults to, so no tentative definition stays global either).
"""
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
D = args.work.resolve()
D.mkdir(parents=True, exist_ok=True)


def source(archive, url, sha256, folder):
    path = D / archive
    if not path.exists():
        urllib.request.urlretrieve(url, path)
    if hashlib.sha256(path.read_bytes()).hexdigest() != sha256:
        raise ValueError("Source checksum mismatch: " + archive)
    result = D / folder
    if not result.exists():
        with tarfile.open(path) as tar:
            tar.extractall(D, filter="data")
    return result


x264 = source("x264-cde9a93.tar.bz2",
    "https://code.videolan.org/videolan/x264/-/archive/cde9a93/x264-cde9a93.tar.bz2",
    "c9e2d621c5d29af351ad92bc5de2fe4b76b26ae113aa8755327f32eebc0a804d", "x264-cde9a93")
commit = "448a9aaa78119e0ac059ed08fa17613df63c780b"
ffmpeg = source("ffmpeg-" + commit + ".tar.gz",
    "https://codeload.github.com/FFmpeg/FFmpeg/tar.gz/" + commit,
    "d44a49e169142f8fb362e487991ce2b0b7e55ef139778d4b317fd7ce57085542", "FFmpeg-" + commit)
here = Path(__file__).resolve().parent / "ios"
for sdk, target, platform, out in [("iphonesimulator", "arm64-apple-ios18.5-simulator", "ios-simulator", "iosSimulatorArm64"),
                                   ("iphoneos", "arm64-apple-ios18.5", "ios", "iosArm64")]:
    sysroot = subprocess.run(["xcrun", "--sdk", sdk, "--show-sdk-path"], capture_output=True, text=True, check=True).stdout.strip()
    cc = subprocess.run(["xcrun", "--sdk", sdk, "--find", "clang"], capture_output=True, text=True, check=True).stdout.strip()
    flags = f"-target {target} -isysroot {sysroot}"
    B = D / ("ios-" + out)
    B.mkdir(exist_ok=True)
    P = B / "installed"
    env = {"PATH": "/usr/bin:/bin:/usr/sbin:/sbin", "CC": cc, "AS": cc}

    def run(command, cwd):
        subprocess.run(list(map(str, command)), cwd=cwd, env=env, check=True)

    X = B / "x264"
    X.mkdir(exist_ok=True)
    run([x264 / "configure", "--prefix=" + str(P), "--host=aarch64-apple-darwin", "--sysroot=" + sysroot,
         "--enable-static", "--enable-pic", "--disable-cli", "--disable-opencl", "--bit-depth=8", "--chroma-format=420",
         "--extra-cflags=" + flags + " -fno-common -Wno-error=implicit-function-declaration", "--extra-asflags=" + flags,
         "--extra-ldflags=" + flags], X)
    run(["make", "-j8"], X)
    run(["make", "install-lib-static", "install-lib-dev"], X)
    F = B / "ffmpeg"
    F.mkdir(exist_ok=True)
    run([ffmpeg / "configure", "--prefix=" + str(P), "--target-os=darwin", "--arch=aarch64", "--enable-cross-compile",
         "--cc=" + cc, "--sysroot=" + sysroot, "--disable-everything", "--disable-autodetect", "--disable-programs",
         "--disable-doc", "--disable-debug", "--disable-network", "--disable-avdevice", "--disable-avfilter",
         "--disable-swresample", "--enable-encoder=libx264,aac", "--enable-muxer=mp4", "--enable-protocol=file",
         "--enable-gpl", "--enable-libx264", "--enable-static", "--disable-shared", "--enable-pic",
         "--extra-cflags=" + flags + " -fno-common -I" + str(P / "include") +
         " -Wno-error=incompatible-function-pointer-types -Wno-error=implicit-function-declaration",
         "--extra-ldflags=" + flags + " -L" + str(P / "lib"), "--pkg-config=false"], F)
    run(["make", "-j8"], F)
    run(["make", "install"], F)
    bridge = B / "mo_export.o"
    run([cc, *flags.split(), "-O2", "-Wall", "-Wno-deprecated-declarations", "-c", "-I" + str(P / "include"),
         here / "mo_export.c", "-o", bridge], B)
    exported = B / "exported.txt"
    exported.write_text("".join(f"_mo_export_{n}\n" for n in ("open", "video", "audio", "close")))
    whole = B / "mo_export_all.o"
    run(["xcrun", "ld", "-r", "-arch", "arm64", "-platform_version", platform, "18.5", "18.5",
         "-exported_symbols_list", exported, bridge,
         *(P / "lib" / n for n in ("libavformat.a", "libavcodec.a", "libswscale.a", "libavutil.a", "libx264.a")),
         "-o", whole], B)
    dest = root / "shared/native" / out
    dest.mkdir(parents=True, exist_ok=True)
    lib = dest / "libmoperator-export.a"
    lib.unlink(missing_ok=True)
    run(["libtool", "-static", "-o", lib, whole], B)
shutil.copyfile(here / "mo_export.h", root / "shared/native/mo_export.h")
print("Built iOS export encoder")
