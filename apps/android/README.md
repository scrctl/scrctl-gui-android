# scrctl GUI for Android

VNC and Mac Screen Sharing client with an optional iPhone Wi-Fi mirror. This Gradle project uses the Rust core
pinned at `vendor/scrctl` and has app ID `org.scrctl.android`. The existing
iPhone mirroring project remains at the repository root. Both builds share an
app ID, so only one can be installed at a time. Verify signing and version code
before replacing an installed build.

From the repository root, with Rust, cargo-ndk and Android NDK installed:

```sh
git submodule update --init vendor/scrctl
./scripts/build-android-core.sh
cd apps/android
./gradlew :app:assembleDebug :app:testDebugUnitTest
```

## Mac High Performance video

The 4K desktop consists of four 3840 × 544 HEVC strips with a shared prediction
chain. MediaCodec runs first. If it rejects 8-bit 4:4:4 strips, the ARM64 XDB
build can use its existing FFmpeg libraries and the same GLES compositor.
Other formats keep the system decoder path. The 1080p retry is session-only.
The device test `HpSoftwareTest` uses synthetic neutral strips and requires
no Mac or login.

## iPhone mirroring

The XDB build uses the repository's pinned embedded XDeviceBridge runtime and
generates Kotlin bindings from the feature-enabled Rust library. It targets
ARM64 Android devices and requires NDK 29.0.14206865, Python 3, CMake and Ninja.

```sh
git submodule update --init vendor/scrctl xdb
./scripts/build-android-core.sh --xdb
cd apps/android
./gradlew -Pscrctl.xdb=true :app:assembleDebug :app:testDebugUnitTest
```

Open **Nearby** to find iPhones and computers on the local network. Use the
Nearby menu for discovery refresh or new Wi-Fi pairing. If necessary, prepare
the Developer Disk Image from the device menu. Select the device to mirror. Tap or drag inside the image to control the iPhone. Android Back closes
the session. The XDB debug build uses `org.scrctl.android.xdb.debug`, with its
own pairing records, and can coexist with the existing installation.

The GUI source snapshot was imported from the OpenScreens project. See
[LICENSE-AGPL](../../LICENSE-AGPL) for its license.
