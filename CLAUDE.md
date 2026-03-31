# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Build & Deploy

```bash
export JAVA_HOME=/home/mori/Android/android-studio/jbr
./gradlew installDebug    # debug build + install to connected device
./gradlew assembleRelease # release build
```

Signing config reads from `local.properties`:
```
signing.storePassword=...
signing.keyAlias=...
signing.keyPassword=...
```
The keystore file is `androidDefault.jks` at the repo root.

Output APK is renamed automatically to `AI_VoskTest_<versionName>_<buildType>.apk`.

## Architecture

Single-activity app (`VoskActivity`) that feeds PCM audio into the Vosk speech recognizer.

**Audio source selection** — a dialog lets the user choose:
- **Internal mic**: Uses `SpeechService` (wraps Android `AudioRecord` internally via vosk-android)
- **USB cam mic**: Uses `UsbNativeAudioManager` to capture raw isochronous PCM from the USB device, downsample 48 kHz stereo → 16 kHz mono, and pipe it into `SpeechStreamService`

**Key classes:**
- `VoskActivity` — UI, permission handling, wires audio source to Vosk
- `UsbNativeAudioManager` — opens USB device via Android USB Host API, claims the UAC (USB Audio Class 1) isochronous IN endpoint, streams raw PCM via `AudioDataListener`
- `UsbAudioCapture` — legacy helper using `AudioRecord` at 48 kHz (currently unused)

**Vosk integration:**
- `SpeechService` — for mic input (push model, vosk-android manages the thread)
- `SpeechStreamService` — for USB input (pull model, reads from a `PipedInputStream`)
- Model is unpacked from assets via `StorageService.unpack(...)` on first run

**USB audio pipeline:**
```
UsbNativeAudioManager (UsbRequest isoc IN)
  → raw 48 kHz stereo PCM bytes
  → onRawPcmReceived: downsample step=12 (every 12 bytes → 2 bytes = 48k stereo → 16k mono)
  → PipedOutputStream → PipedInputStream
  → SpeechStreamService (Vosk) at 16000 Hz
```

**Dependencies of note:**
- `com.alphacephei:vosk-android:0.3.75` — Vosk ASR
- `com.herohan:UVCAndroid:1.0.11` — UVC camera helper (used only if video preview is needed; not part of the audio path)
- `net.java.dev.jna:jna` — required by Vosk native layer

## USB Audio Notes

- USB Audio Class 1 devices always use **isochronous** endpoints. Use `UsbRequest` (not `bulkTransfer`) for isochronous IN reads.
- After `claimInterface`, call `setInterface` to activate the alternate setting that has endpoints (alternate 0 is zero-bandwidth by default).
- Android USB Host API: `requestWait(timeout)` requires API 26+; use `requestWait()` (blocks) on API 24/25 and rely on `mConnection.close()` in `stop()` to unblock it.
- The model runs at 16 kHz mono; always downsample before feeding `SpeechStreamService`.
