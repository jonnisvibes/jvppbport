# Building

The build needs no ROM and no GBA toolchain: the game's data tables are
pre-laid-out in `JVPPBPort/gen/` (layouts and addresses only, no game data),
and the program takes the data itself from your ROM when it first starts.

Tested on Ubuntu 26.04 (under WSL2 on Windows 11).

## Linux

```sh
sudo apt install build-essential python3 curl libx11-dev libxext-dev libwayland-dev \
    libxkbcommon-dev libpulse-dev libasound2-dev libudev-dev libdbus-1-dev zenity
make -j$(nproc)
build-JVPPBPort/jvppbport
```

The first build downloads SDL3's source into `build-JVPPBPort/sdl/` (checked
by its SHA-256) and builds it with CMake (the system's `cmake`, or CMake's
own release downloaded into `build-JVPPBPort/cmake/`, also checked). The
`-dev` packages above are what SDL needs to build its X11, Wayland, sound and
controller support; see SDL's
[Linux build notes](https://wiki.libsdl.org/SDL3/README-linux#build-dependencies)
for the full list.

RetroAchievements on Linux uses the system's libcurl (`libcurl.so.4`), opened
when it's needed; the program runs without it.

`zenity` is only for the ROM file picker; without it, drop the ROM on the
window instead. If a file named `baserom.gba` is in the folder you start the
program from, it's used without asking.

On Linux the data folder (save, settings, data from your ROM, log) is
`build-JVPPBPort/`, next to the program.

## Windows (cross-compiled from Linux)

```sh
sudo apt install mingw-w64 curl
make win -j$(nproc)
```

This downloads SDL3's source into `build-JVPPBPort-win/sdl/` (checked by
its SHA-256), builds it with CMake and MinGW, and builds
`build-JVPPBPort-win/JVPPBPort.exe`: one file with SDL3 and the C runtime
built in, needing no DLLs. The debug information is kept separately in
`build-JVPPBPort-win/JVPPBPort.debug`; keep it to read crash reports:

```sh
x86_64-w64-mingw32-addr2line -f -p -e build-JVPPBPort-win/JVPPBPort.debug ADDRESS...
```

(the addresses are the ones listed under the crash in `jvppbport.log`).

`make release` builds the Windows program and packs the release zips in
`release/`, with their SHA-256 sums.

## Android (built on Linux)

No Gradle or Android Studio needed: the Makefile drives the Android SDK's
command-line tools directly. You need Java 17 and the Android SDK in
`~/Android/sdk` (or set `ANDROID_HOME`) with these packages, installed with
the SDK's `sdkmanager`:

```sh
sudo apt install openjdk-17-jdk-headless curl
sdkmanager "platform-tools" "platforms;android-35" "build-tools;36.0.0" "ndk;28.2.13676358"
make android -j$(nproc)
```

This downloads SDL3's source into `build-JVPPBPort-android/sdl/` (checked by
its SHA-256), builds it and the game for 64-bit ARM (Android 8.0 and newer),
and makes `build-JVPPBPort-android/JVPPBPort.apk`.

The first build makes a signing key, `~/Android/jcppbport.keystore`, with a
random password in `~/Android/jcppbport.keystore.pass`. Keep both: Android
only installs an update over an app signed with the same key. Your builds
can't update the official release's app (or the other way round) because the
keys differ; uninstall first, and copy your save out before you do.

## Clean

```sh
make clean
```

## Settings for testing

The program reads a few environment variables, mostly for automated tests
(none are needed to play). The useful ones:

| Variable | Effect |
|---|---|
| `JVPPBPORT_DATA_DIR=folder` | use another data folder (keeps tests away from your real save) |
| `JVPPBPORT_ROM=file` | take the ROM from this file at first start, without asking |
| `JVPPBPORT_GBAVIEW=1` | the original 240x160 scrolling view, as on the GBA |
| `JVPPBPORT_MUTE=1` | no sound device |
| `JVPPBPORT_CONSOLE=1` | Windows: show messages in a console instead of the log file |

The rest (scripted button presses, screenshots, game-state dumps, test
hooks) are described in the comments of `JVPPBPort/src/platform.c` and
`JVPPBPort/src/testhooks.c`.
