# Vosk Android Demo (Extended Version)

An extended version of [Alpha Cephei's Vosk Android Demo](https://github.com/alphacep/vosk-android-demo), built for the MTK Android [Innocomm sog36] platform. Adds offline speech recognition with USB camera microphone audio capture.

<p align="center">
  <img src="doc/demo001.png" width="250" alt="Demo Screenshot 1" />
  <img src="doc/demo002.png" width="250" alt="Demo Screenshot 2" />
  <img src="doc/demo003.png" width="250" alt="Demo Screenshot 3" />
</p>

---

## Features

- **Offline speech recognition**: Runs entirely on-device with no internet connection required.
- **Multi-language switching**: Dropdown to select English / Chinese / Japanese; automatically loads the corresponding model. Defaults to Chinese.
- **USB camera microphone**: Captures PCM audio directly from USB Audio Class (UAC) devices via JNI + Linux `USBDEVFS` isochronous transfers, bypassing the Android Java USB API's isochronous limitation.
- **File recognition**: Select a WAV file (16kHz Mono 16-bit) from device storage for direct transcription.
- **Live microphone recognition**: Supports both the internal microphone and USB camera microphone, with pause/resume.
- **Timestamped history**:
  - Each result is prefixed with `[HH:mm:ss]`.
  - Up to 50 lines retained; auto-scrolls to the latest result.
  - FAB clear button to wipe the history.
- **Automatic model deployment**: On startup, unpacks the model from `assets` to internal storage; shows the model name and locks controls while loading.
- **Company QR code watermark**: Displays a QR code linking to `https://www.innocomm.com/` with the company logo as a semi-transparent overlay at the center of the screen.

---

## Architecture

### Audio source paths

```
Internal mic:  SpeechService (Vosk) <- AudioRecord

USB camera:    SpeechStreamService (Vosk)
                 <- PipedInputStream
                 <- onRawPcmReceived (downsample 48kHz Mono -> 16kHz Mono)
                 <- JNI nativeStreamLoop (USBDEVFS isochronous URB pool)
                 <- UsbDeviceConnection.getFileDescriptor()

WAV file:      SpeechStreamService (Vosk)
                 <- InputStream (skip 44-byte WAV header)
                 <- ContentResolver.openInputStream(uri)
```

### USB audio downsampling

USB Audio Class devices output **48kHz Mono 16-bit PCM**. Vosk requires **16kHz Mono 16-bit**:
one sample is kept for every 3 (step = 6 bytes), yielding an output rate of 32,000 bytes/sec.

### JNI USB Isochronous (`app/src/main/cpp/usb_isoc.cpp`)

- Ring URB pool: 4 URBs x 8 iso packets, continuously cycling submit / REAPURBNDELAY.
- `USBDEVFS_SETINTERFACE` is called from C to switch the alternate setting.
- UAC1 `SET_CUR` configures the device sample rate.
- Each batch of PCM data is delivered to Java via `DataCallback.onData(byte[])`.

---

## Model Setup

1. Download the required language models from [Vosk Models](https://alphacephei.com/vosk/models) and unzip.
2. Place the model directories under `models/src/main/assets/`:
   ```
   models/src/main/assets/
   ├── model-en-us/
   ├── model-small-cn-0.22/
   └── model-small-ja-0.22/
   ```
3. `models/build.gradle` **automatically scans** the `assets/` subdirectories and generates a `uuid` for each — no manual edits needed.
4. To add a new language, add the corresponding entries to the `LANG_LABELS` / `MODEL_NAMES` arrays in `VoskActivity.java`.

---

## Build Requirements

| Item | Version |
|------|---------|
| Android Studio | Hedgehog+ |
| NDK | 28.x |
| CMake | 3.22+ |
| Java | 17 (Android Studio JBR) |
| minSdk | 24 |
| targetSdk | 36 |

```bash
export JAVA_HOME=/path/to/android-studio/jbr
./gradlew installDebug
```

---

## Audio Testing Tool

`doc/gen_speech_commands.py` generates test audio files:

- Uses Microsoft Edge TTS to synthesize Traditional Chinese (Taiwan) speech.
- Merges multiple commands with 3-second silence gaps between them.
- Outputs **16kHz Mono 16-bit WAV** compatible with Vosk.

```bash
python3 doc/gen_speech_commands.py
# Requires: edge-tts, ffmpeg
```

---

## License

MIT License — see [LICENSE](LICENSE) for details.

Speech recognition powered by [Vosk](https://alphacephei.com/vosk/) (Apache 2.0).
Models sourced from [alphacephei.com/vosk/models](https://alphacephei.com/vosk/models) — see individual model pages for license details.

- **Developed by**: InnoComm
- **Maintained by**: Mori Lin

## Credits

- **Original project**: [vosk-android-demo](https://github.com/alphacep/vosk-android-demo) by Alpha Cephei Inc.
- **Core engine**: [Vosk API](https://alphacephei.com/vosk/)
- **Additions**: multi-language switching, USB camera microphone via JNI, Simplified-to-Traditional conversion, timestamped history, WAV file recognition, company QR code watermark.


