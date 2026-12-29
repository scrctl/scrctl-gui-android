# scrctl GUI for Android

Build one GUI APK for VNC, Mac High Performance, Sunshine, SPICE and XDB. Proxmox VE
requests a SPICE console for the selected VM. It has its own login and saved
profile, and uses the same SPICE engine as a direct connection or imported
viewer file.

Select Sunshine, enter the host and base port (default 47989), then approve the PIN on the host to launch or resume an app. Up to four gamepads are supported with a compatible virtual gamepad driver on the host.

When the session is no longer visible, VNC pauses pixel requests on the existing connection and refreshes the viewport on return. Mac High Performance, Sunshine, direct SPICE, Proxmox and XDB can stop streaming and reopen the transport for the same session. Returning may require authentication or recreate virtual devices. Sunshine only resumes the original running app on the paired host. One-use viewer tickets and active transfers can prevent suspension. Android can still reclaim the app or close its sockets.

Use JDK 17, Android SDK 36, NDK 29.0.14206865, Rust with cargo-ndk, CMake,
Ninja and Python 3. Install the Rust targets aarch64-linux-android,
armv7-linux-androideabi and x86_64-linux-android. Run from the repository root.

```sh
git submodule update --init vendor/scrctl xdb
./scripts/build-android-core.sh
cd apps/android
./gradlew :app:assembleDebug :app:testDebugUnitTest -Pscrctl.isolatedDebug=true
python3 ../../tools/check_gui_apk.py app/build/outputs/apk/debug/app-debug.apk
```

CI uses the isolated debug ID `org.scrctl.android.engines.debug`. Previously
installed test applications have separate data. The release ID remains
`org.scrctl.android`. The repository root also contains an independent SDK
validation project with that ID.

## Engines and devices

The desktop binding `librfb_ffi.so` is available on ARM64, ARMv7 and x86_64.
It has no dependency on the iPhone runtime. On ARM64, **Nearby** also offers
iPhone discovery, pairing and mirroring through the standalone `libxdb_ffi.so`.
Use the Nearby menu to pair or prepare the Developer Disk Image. Pairing
records belong to the SDK.

The 4K Mac desktop consists of four 3840 × 544 HEVC strips with a shared
prediction chain. MediaCodec runs first. ARM64 includes FFmpeg as a fallback
for rejected 8-bit 4:4:4 strips. The HEVC helper has no dependency on the XDB
client. Other architectures use the platform decoders. The 1080p retry is
session-only. The device test `HpSoftwareTest` uses synthetic neutral strips
and requires no Mac or login.

The GUI source snapshot was imported from the OpenScreens project. See
[LICENSE-AGPL](../../LICENSE-AGPL) for its license.
