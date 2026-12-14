"""Build export-only software codecs from pinned, unmodified upstream sources."""
import argparse
import hashlib
import os
from pathlib import Path
import platform
import shutil
import subprocess
import tarfile
import urllib.request

parser = argparse.ArgumentParser()
parser.add_argument('--ndk', type=Path, required=True)
parser.add_argument('--work', type=Path, required=True)
parser.add_argument('--abi', action='append', choices=['arm64-v8a', 'armeabi-v7a', 'x86', 'x86_64'])
args = parser.parse_args()
root = Path(__file__).resolve().parents[2]
D = args.work.resolve()
D.mkdir(parents=True, exist_ok=True)
def source(archive, url, sha256, folder):
    path = D / archive
    if not path.exists():
        urllib.request.urlretrieve(url, path)
    if hashlib.sha256(path.read_bytes()).hexdigest() != sha256:
        raise ValueError('Source checksum mismatch: ' + archive)
    result = D / folder
    if not result.exists():
        with tarfile.open(path) as tar:
            tar.extractall(D, filter='data')
    return result

x264 = source('x264-cde9a93.tar.bz2',
    'https://code.videolan.org/videolan/x264/-/archive/cde9a93/x264-cde9a93.tar.bz2',
    'c9e2d621c5d29af351ad92bc5de2fe4b76b26ae113aa8755327f32eebc0a804d', 'x264-cde9a93')
commit = '448a9aaa78119e0ac059ed08fa17613df63c780b'
ffmpeg = source('ffmpeg-' + commit + '.tar.gz',
    'https://codeload.github.com/FFmpeg/FFmpeg/tar.gz/' + commit,
    'd44a49e169142f8fb362e487991ce2b0b7e55ef139778d4b317fd7ce57085542', 'FFmpeg-' + commit)
host = 'darwin-x86_64' if platform.system() == 'Darwin' else 'linux-x86_64'
T = args.ndk.resolve() / 'toolchains/llvm/prebuilt' / host / 'bin'
targets = {'arm64-v8a': ('aarch64', 'aarch64-linux-android'),
           'armeabi-v7a': ('arm', 'armv7a-linux-androideabi'),
           'x86': ('x86', 'i686-linux-android'), 'x86_64': ('x86_64', 'x86_64-linux-android')}
for abi in args.abi or targets:
    arch, triple = targets[abi]
    B = D / abi
    B.mkdir(exist_ok=True)
    P = B / 'installed'
    cc = str(T / (triple + '29-clang'))
    env = os.environ.copy()
    env.update(CC=cc, AS=cc, AR=str(T/'llvm-ar'), RANLIB=str(T/'llvm-ranlib'), STRIP=str(T/'llvm-strip'), PKG_CONFIG_LIBDIR=str(P/'lib/pkgconfig'), PKG_CONFIG_PATH='')
    def run(command, cwd):
        subprocess.run(list(map(str, command)), cwd=cwd, env=env, check=True)
    X=B/'x264';X.mkdir(exist_ok=True)
    run([x264/'configure','--prefix='+str(P),'--host='+triple,'--enable-static','--enable-pic','--disable-cli','--disable-opencl','--bit-depth=8','--chroma-format=420','--extra-cflags=-fPIC -Wno-error=implicit-function-declaration','--extra-ldflags=-Wl,-z,max-page-size=16384'] + (['--disable-asm'] if arch.startswith('x86') else []), X)
    run(['make','-j4'],X);run(['make','install-lib-static','install-lib-dev'],X)
    F=B/'ffmpeg-native';F.mkdir(exist_ok=True)
    run([ffmpeg/'configure','--prefix='+str(P),'--target-os=android','--arch='+arch,'--enable-cross-compile','--cc='+cc,'--ar='+str(T/'llvm-ar'),'--ranlib='+str(T/'llvm-ranlib'),'--strip='+str(T/'llvm-strip'),'--disable-everything','--disable-autodetect','--disable-programs','--disable-doc','--disable-debug','--disable-network','--disable-avdevice','--disable-avfilter','--disable-swresample','--disable-x86asm','--enable-encoder=libx264,aac','--enable-muxer=mp4','--enable-protocol=file','--enable-gpl','--enable-libx264','--enable-static','--disable-shared','--enable-pic','--extra-cflags=-fPIC -I'+str(P/'include')+' -Wno-error=incompatible-function-pointer-types -Wno-error=implicit-function-declaration','--extra-ldflags=-Wl,-z,max-page-size=16384 -L'+str(P/'lib'),'--pkg-config=false','--pkg-config-flags=--static'] + (['--disable-inline-asm'] if arch == 'x86' else []), F)
    run(['make','-j4'],F);run(['make','install'],F)
    out = root / "app/src/main/jniLibs" / abi / "libmoperator-video.so"
    out.parent.mkdir(parents=True, exist_ok=True)
    subprocess.run([str(T/(triple+'29-clang')),'-shared','-fPIC','-O2','-Wall','-Wextra','-Wno-unused-parameter','-Wl,-z,max-page-size=16384','-Wl,-z,defs','-Wl,-Bsymbolic','-Wl,--exclude-libs,ALL','-I'+str(P/'include'),str(Path(__file__).with_name('bridge.c')),'-L'+str(P/'lib'),'-lavformat','-lavcodec','-lswscale','-lavutil','-lx264','-lm','-lz','-ldl','-o',str(out)],check=True)
    subprocess.run([str(T/'llvm-strip'),'--strip-unneeded',str(out)],check=True)
    assert out.read_bytes()[:4] == b'\x7fELF'
shutil.copyfile(ffmpeg / 'COPYING.GPLv2', root / 'app/src/main/assets/VIDEO-ENCODER-LICENSE.txt')
print('Built video encoder:', args.abi or list(targets))
