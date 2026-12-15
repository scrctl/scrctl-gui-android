# Android validation status

Current SDK pin: **XDeviceBridge 1.4.0**, commit
`2ac3ae68335280aa80c1ab084a46e19da029fa10`.
App ABI: arm64-v8a. This App primarily validates embedding XDeviceBridge in an
Android application. Results below cover development/debug APKs, not a release
or store-distributed build.

This document summarizes completed acceptance and remaining boundaries, rather
than intermediate debugging attempts. Hardware results retain their tested SDK
revision: they are not a claim that every scenario was rerun on the current pin.

## Adaptive DCT offline benchmark on Xiaomi 13 Ultra

On 2026-12-15 an arm64 offline harness used the Core decoder and the Android
Vulkan compute path on Adreno 740. Core baseline `4ba66a0` and Android
`96b7da3` were compared with packed jobs and CPU handling of repeated and
DC-only tiles. Core `e2e64be` also includes the second writeback change below.
The harness bypassed app registration, networking and window presentation.

Each comparison used A/B/B/A order. After three warmups per run we measured
19 iterations at 1920 × 1080 or 11 at 3008 × 1692, reversing the backend
order on alternate iterations. Values are medians of the two run medians
in ms. The first and last decoded buffers matched the software output
byte for byte in each case.

| Synthetic full desktop input | Before | After |
| --- | ---: | ---: |
| 1080p, every eighth tile starts a new predictor | 4.92 | 2.41 |
| 1080p, DC only | 4.86 | 2.98 |
| 1080p, AC length 16 | 5.89 | 4.86 |
| 1080p, AC length 48 | 10.07 | 7.82 |
| 3008 × 1692, mixed AC lengths, first comparison | 16.87 | 14.39 |

In a separate paired run on the same mixed input, filling CPU gaps and
reading back the complete frame reduced the post-fence stage from 2.51 to
1.73 ms and total decode from 14.29 to 13.27 ms. The software path took
14.72 ms in the latter runs. It remained faster on simple 1080p repeats
(1.91 ms). These results do not determine live frame rate or a universal
backend preference. Signed APK integration, live sessions and other GPUs
require independent verification.

## Foreground VNC session recovery on Xiaomi 13 Ultra

Build 134 (GUI `27026a0`, Core `deb73e0`) was installed over build 133 with
app data preserved. A standard RFB server sent two numbered frames about 320 ms
apart. It then stopped servicing the original TCP connection for 95 seconds
while continuing to accept new connections. The phone remained in the session.

Without user input, the server accepted a second connection 37.4 seconds after
the stall began. It sent a new frame 89 ms after accept and the phone displayed
the new green test pattern. Once the desktop became static, the server answered
one full refresh with the same pixels. For the next 93 seconds the client kept
the same connection without another full refresh. Disconnecting from the session
toolbar closed it. In the build 133 baseline, no second connection was accepted
during the 38 seconds between the start of the stall and server shutdown.
The fixture exercised a silent connection after first paint. A physical handoff
between Wi-Fi access points was not exercised on this phone.

## Experimental Vulkan presentation on Xiaomi 13 Ultra

Android build 128 (GUI `e7cad43`, Core `6ee33b2`) was installed over the previous
signed build. Software is the default. Run the same numbered 60 Hz animation on
a 4112 × 2570 Mac desktop with one connected phone. Use High quality and manual
live streaming. Check the negotiated encoding during playback. In the Vulkan
runs, confirm both a decoded DCT surface presentation and a new coefficient
batch submitted while the previous GPU batch is in flight. A cold connection
that selected ZRLE was excluded from the DCT comparison.

Join numbers visible in phone screenshots to actual draw times on the Mac,
calibrating the two clocks before and after each run. The age columns use the
midpoints of 18 acquisition intervals per run. Count changes in the visible
number in the on-device screen recording over the same 32-second section.

| Order | Visible age P50 (ms) | Visible age P90 (ms) | Different images/s | Frame interval P90 (ms) | Intervals over 100 ms |
| --- | ---: | ---: | ---: | ---: | ---: |
| Software A1 | 241 | 355 | 16.63 | 152 | 76 |
| Vulkan B1 | 261 | 836 | 16.58 | 118 | 58 |
| Vulkan B2 | 216 | 427 | 11.84 | 173 | 109 |
| Software A2 | 242 | 447 | 13.90 | 162 | 99 |

Live throughput varied between runs. Screenshot acquisition and clock
calibration contribute uncertainty to age estimates. These runs verify
overlapped decoding and direct presentation, but do not establish a consistent
improvement in visible latency or smoothness.

## Remote desktop Bitmap writes on Xiaomi 13 Ultra

Android build 115 (GUI change `5d85660`, Core `c4be928`) used a locally
signed release APK on the physical phone. The native pixel tests compared
partial rectangles and mixed-alpha colors with Bitmap.setPixels, checked
the surrounding pixels and bitmap generation, and exercised full NEON blocks
and leftover pixels. Both preview transport tests passed on the same build.

For the CPU write comparison, feed an opaque 1504 × 640 BGRA band from the
same direct buffer to each path, alternate their order, discard five warmup
pairs, and time 40 pairs using the same destination bitmap. Check a resulting
pixel outside the timed interval. The old Java array conversion and setPixels
had a median of 2.30 ms and P90 of 2.50 ms. The native direct write measured
0.29 and 0.32 ms respectively. Both timings exclude Rust serialization, GPU
upload and display presentation.

For a live check, use one client, High quality, manual live streaming, and the
same 3008 × 1692 Mac display running a numbered animation at a scheduled 60 Hz.
Switch Balanced to High and confirm the encoding during playback. Each run
sampled nine phone screenshots at four-second intervals and checked the
displayed number against the source clock. Median age was 1.19 s on build 113
and 1.06 s on 115, both with Adaptive DCT. Screenshot acquisition brackets
alone gave roughly ±0.33–0.50 s per sample. The difference cannot establish an
end-to-end improvement. On 115 a separate series of socket samples during
the same run still observed a 12.0 MB receive queue (decimal).

### Core ee26118 live regression check

Xiaomi 13 Ultra builds 115 and 116 used Core `c4be928` and `ee26118`
respectively. Both used the native bitmap path, manual Live, High quality and
the same Mac display 3, 3008 × 1692. The Mac ran the same numbered 60 Hz
animation once per build. In both runs socket checks identified a single
client and all nine phone screenshots reported Adaptive DCT.

During source seconds 3–37, handset TCP receive queue samples, taken about
every 0.26 s, had medians of 10.84 / 8.50 MB and nearest-rank P90 values of
11.97 / 12.17 MB (115 / 116, decimal MB). Peaks were 13.09 / 13.16 MB.
The median age of the visible number was 1.110 / 0.996 s across the nine
screenshots; the median acquisition half-width was 0.35 / 0.36 s. This
single before/after pair showed a smaller typical queue with comparable
peaks, and cannot resolve the 0.11 s difference in end-to-end latency.

### Bulk pixel export and partial Bitmap synchronization

On Xiaomi 13 Ultra compare the baseline (A, Core `ee26118`), bulk return (B, Android `27e8842`, Core `bd2bdb4`), and bulk return with partial back-buffer synchronization (C, Android `532f5d4`, same Core). For the fixed-input decoder/export workload and its stage timings see the [Core validation record](https://github.com/scrctl/scrctl/blob/main/core/README.md#mobile-pixel-export-and-presentation).

During the live runs the Mac replayed the same numbered animation on its built-in display (2056 × 1285 points at 2×). Use one client, manual Live and High quality. Verify Adaptive DCT in the panel. Sample the handset socket receive queue during source seconds 3–37 and read the source marker from the handset screenshots. Exclude the B run interrupted by touch.

| Run | Mac socket output (MB/s) | Receive queue P50 / P90 (MB) | Displayed age P50 / P90 (s) | Readable screenshots |
|---|---:|---:|---:|---:|
| A | unmeasured | 4.13 / 13.10 | 0.824 / 1.296 | 8 |
| B (clean) | 11.88 | 10.86 / 12.95 | 1.729 / 1.808 | 9 |
| C | 13.83 | 6.58 / 11.49 | 1.102 / 1.394 | 9 |

Queue and throughput use decimal bytes. The starting queues differed, and the Mac sent more bytes per second during C. The capture bracket on an individual age sample was typically about ±0.35–0.40 s. These samples show substantial latency under load. They cannot isolate a change in processing capacity. In a separate moving-square check, each of three sampled screenshots of C showed one square with no trail in the test window.

To isolate the Android bitmap stage, use two identical 2056 × 1285 starting bitmaps and alternate implementation order per step on the phone. Replay the same sequence of 100 updates with a fixed patch, moving patches, mixed regions, and a full update every 20 steps. Include synchronization, native pixel writes and swapping buffers in the timer. Compare changed-band corners every step and all pixels at the end (checksum `ac54a5929b865bc5`).

| One fixed sequence | B, whole-bitmap synchronization | C, damage bounds |
|---|---:|---:|
| Total processing | 236.37 ms | 44.96 ms |
| Per-update P50 / P90 | 2.291 / 2.378 ms | 0.142 / 0.909 ms |
| Bytes copied to synchronize buffers | 1,003,944,800 | 80,570,048 |

Both paths issued 95 copies. The difference came from copying smaller regions. The five full updates took a median of 2.64 ms on both. This test excludes the decoder, network and display compositor.

## Build and automated checks

- JDK 17, Android SDK 36 and NDK 29.0.14206865 build the debug APK and test APK.
  JVM geometry tests and Android lint have passed locally.
- The five geometry tests cover aspect/padding, rotations, inverse touch mapping,
  invalid geometry and dragging outside the visible content.
- [CI for App commit b0da699](https://github.com/scrctl/scrctl-android/actions/runs/40878990336)
  passed with the current SDK pin. It builds the debug APK, runs JVM tests and
  lint, and packages matching sources. It does not run iPhone hardware acceptance.
- On-device instrumentation covers independent embedded Server ports, SDK version,
  request interruption/close races and simulated foreground/network transitions.
  These are physical Android instrumentation tests, not emulator results or proof
  of physical Wi-Fi switching.

## Real-device acceptance

Hardware coverage uses a Xiaomi 13 Ultra (Android API 36, 4 KiB pages) and
an iPhone14,4 running iOS 27.0.1 over Wi-Fi.

| Capability | Confirmed result | Evidence scope |
| --- | --- | --- |
| Pairing and mirror | The user completed Wi-Fi pairing, connection and visible mirroring, and confirmed touch input. A new App-owned pairing also passed discovery and advancing-frame checks. | Initial SDK and NSD integration, 2026-10-27 |
| Native discovery | System-registered peers reach the SDK list; warm discovery, lost-service eviction, shared leases and final-close cleanup pass. The paired iPhone produces three advancing decoded frames. | NSD revision `f797fe3`; repeated on SDK 1.1.0 |
| Discovery cleanup | Backgrounding releases the App UID's active NSD discovery and service-info requests, confirmed through Android system diagnostics. | NSD integration, 2026-10-27 |
| DDI status | Three successive authenticated status queries confirm the mount, each within the test's ten-second limit. | Revision `bb07cae`; repeated on SDK 1.1.0 |
| Fresh DDI preparation | Empty-cache download, verification, Apple ticket acquisition, installation and mount verification pass; a new session receives advancing video frames. | Revision `bb07cae`, 2026-10-27; details below |
| Pairing brand | The real App progress and macOS DNS-SD observation both show `scrctl - Xiaomi 13 Ultra`, with the expected Apple service type and TXT values. | Revision `9d607ee`; advertisement and cancellation only, not a new completed pairing |
| Multi-touch | Five simultaneous contacts, movement, individual release and final zero-contact state reach the iPhone. A two-finger CANCEL also returns to zero. | Revision `09a03d3`, 2026-10-29; automated actual View-to-device test |

Native NSD is enabled on API 34+; earlier versions or unavailable native discovery
use direct mDNS. Pairing advertisements retain the SDK implementation because the
public Android registration API cannot set the exact SRV target. Acceptance of
native NSD does not establish the fallback on every supported Android version.

### DDI download, installation and cancellation

The opt-in Android `DdiLifecycleTest` used the existing App-private pairing and a
separate empty cache. It removed the DDI and independently confirmed both
`mounted:false` and `cryptex_installed:false` before preparation.

Cancellation after nonzero download progress completed cleanup without leaving a
staging directory or version lock; independent status still confirmed absence.
A retry starting from an empty cache downloaded and verified all five assets,
obtained the Apple ticket, uploaded and installed
`com.apple.MobileAsset.DDI` version `27.1.5228.8`. Independent status confirmed
installation and mount state, followed by three advancing decoded video frames.
HTTPS verification remained enabled using the App's Android system trust roots.

Separate actual GUI testing also started with an absent DDI and empty normal
App cache. Prepare DDI displayed transfer progress and then
**DDI prepared. You can now mirror this iPhone.**
A further GUI transfer cancellation displayed
**Cancelled. Completed device changes are not rolled back.** and re-enabled the
controls. Retrying succeeded, and Connect visibly displayed the iPhone screen.
That GUI retry could reuse assets downloaded before cancellation.

The existing pairing-record digest stayed unchanged. These checks establish
fresh preparation and cancellation/retry on this device pair; they do not prove
rollback or cancellation at every signing/device-commit stage. DDI removal is
explicitly opt-in; ordinary test runs skip it. See the
[README test instructions](../README.md#build).

### Multi-touch and SDK update coverage

`MultitouchTest` launched the actual Activity, selected the paired iPhone and
connected its mirror. It dispatched multi-pointer MotionEvents through
MirrorView, using pointer IDs different from XDB slots. An iPhone Safari observer
confirmed the resulting contacts. This is automated View-to-device acceptance,
not manual five-finger interaction on the Android glass.

The three embedded-runtime instrumentation cases also passed with the 1.4.0
development revision `09a03d3`, including the final input-release TCP drain fix.
Earlier SDK 1.1.0 checks passed all six embedded-runtime/NSD cases; SDK 1.3.0
passed the three embedded-runtime cases. The final 1.4.0 pin has CI coverage as
linked above; no additional full hardware rerun is claimed for that pin.

## Preview refresh without a fixed client cap

The preview loop no longer sleeps to fill a fixed 50 ms interval. The debug APK
built and was installed with `adb install -r` on the existing Xiaomi 13 Ultra;
its saved pairing connected to the iPhone and the actual fullscreen mirror
showed advancing content. Two sampled screen images differed within the mirrored
content area. The phone's `dumpsys gfxinfo` counter reported zero, so no measured
preview FPS or power improvement is claimed. This check retained the pinned
1.4.0 SDK and software decoding; it does not validate MediaCodec or the newer
Server's optional `max_fps` API.

## Remote desktop session diagnostics

The local arm64 test APK (build 98, Core `f8acbf2`) ran on a Xiaomi 13 Ultra
against the existing Linux x11vnc server. Open the session's Display Settings and
enable Debug Information. The overlay is off initially. A 12-second X11 window
with changing colors produced 16 received RFB framebuffer updates and 16 Core
publications per second in the sampled interval, with a 0 B TCP receive queue.
Both rates returned to zero after the animation ended. Turning Debug Information
off hid the overlay, and disconnecting returned to the connection library.

The Android test build displays Unknown for distinct frames actually presented
and updates replaced before presentation. The test establishes that the overlay
responds to live input and that the switch works on that device. It does not
measure Android presentation FPS.

## Remaining acceptance boundaries

- Physical network loss/switch and foreground restoration during an active mirror;
  simultaneous Ethernet/Wi-Fi, IPv6 scope and multiple-interface behavior.
- Visible device confirmation of the Android UI's Home, volume and Lock controls.
- Cancellation during signing or the final device-side commit. Cancellation does
  not promise rollback of completed installation changes.
- Other Android/iPhone models and OS versions, 16 KiB page devices, other ABIs and
  long sessions.
- Release signing, distribution and installation of a release APK are outside
  this debug-App acceptance.

## Preserve device state when testing

Use `adb install -r` and direct `adb shell am instrument` for an already paired
App. The project also sets
`android.injected.androidTest.leaveApksInstalledAfterRun=true` for its pinned
Android Gradle plugin. Do not clear App data or uninstall it as routine test
cleanup. Pairing records remain SDK-owned in App-private persistent storage.
Destructive DDI lifecycle tests require explicit opt-in; read-only status checks
should resolve uncertain device state before retrying an installation.
