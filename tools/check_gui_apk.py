"""Check the packaged engines and keep desktop sessions independent of XDB."""
import hashlib
import json
from pathlib import Path
import sys
import zipfile

with zipfile.ZipFile(Path(sys.argv[1])) as apk:
    for abi in ("arm64-v8a", "armeabi-v7a", "x86_64"):
        core = apk.read(f"lib/{abi}/librfb_ffi.so")
        if b"libxdb_client.so" in core:
            raise SystemExit(f"{abi} desktop library unexpectedly depends on XDB")
    arm = "lib/arm64-v8a/"
    if b"libxdb_client.so" not in apk.read(arm + "libxdb_ffi.so"):
        raise SystemExit("Missing standalone XDB linkage")
    decoder = apk.read(arm + "libscrctl_hp_hevc.so")
    if b"libavcodec.so" not in decoder or b"libxdb_client.so" in decoder:
        raise SystemExit("Unexpected HEVC helper dependencies")
    metadata = json.loads(apk.read("assets/native-build.json"))
    if metadata["sdk_version"] != "1.7.0" or b"hevc_mediacodec" not in apk.read(arm + "libavcodec.so"):
        raise SystemExit("Expected XDB 1.7.0 with MediaCodec-capable FFmpeg")
    for library, digest in metadata["libraries"].items():
        if hashlib.sha256(apk.read(arm + library)).hexdigest() != digest:
            raise SystemExit(f"Native library differs from build manifest: {library}")
    print("Verified desktop libraries for three ABIs, standalone XDB and ARM64 HEVC")
