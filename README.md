# Vosk Android Demo (Extended Version)

基於 [Alpha Cephei's Vosk Android Demo](https://github.com/alphacep/vosk-android-demo) 的強化版本，專為 Android 平台開發的離線語音識別工具。

<p align="center">
  <img src="doc/demo001.png" width="250" alt="Demo Screenshot 1" />
  <img src="doc/demo002.png" width="250" alt="Demo Screenshot 2" />
</p>


## 🌟 主要功能 (Features)

- **離線語音識別**：完全離線運行，無需互聯網連接，保護隱私且響應迅速。
- **繁體中文支持**：內建簡轉繁轉換功能（Transliteration），支援繁體中文輸出。
- **多種識別模式**：
  - **麥克風即時識別**：支援即時語音轉文字，並具備暫停與繼續功能。
  - **音訊檔案識別**：支援從手機中選擇音訊檔案（如 WAV）進行離線識別，並支援自動跳過 44-byte WAV 標頭。
- **Material 3 UI**：採用現代化的 Material Design 3 界面。
- **歷史記錄顯示**：
  - 自動添加時間戳記。
  - 支援自動滾動查看最新結果。
  - 支援手動清除識別歷史。
- **模型自動部署**：啟動時自動解壓 `assets` 中的型號至內部儲存空間。

---

## 🎙 音訊測試工具 (Audio Testing Tool)

專案中的 `doc/gen_speech_commands.py` 是一個實用的 Python 腳本，用於生成測試用的音訊檔案：

- **Edge TTS 整合**：利用 Microsoft Edge 的 TTS 服務，生成自然流暢的台灣繁體中文語音。
- **自動化合併**：將多個語音指令（如「開始語音辨識」、「向上移動」等）自動合併為一個長音檔。
- **自定義間隔**：在每個指令之間自動插入 3 秒的靜音，方便測試識別器的反應與準確性。
- **標準化輸出**：輸出的 WAV 檔案已預先設定為 **16000Hz, Mono, 16-bit**，完全符合 Vosk 辨識器的格式要求。

使用方法：
```bash
python3 doc/gen_speech_commands.py
```
*需安裝 `edge-tts` 與 `ffmpeg`。*

---


## 📦 模型設置 (Model Setup)

1. 將 Vosk 離線模型下載並解壓。
2. 將模型文件夾放入 `app/src/main/assets`。
3. 確保在 `VoskActivity.java` 中配置的模型路徑與文件夾名稱一致：
   ```java
   StorageService.unpack(this, "model-small-cn-0.22", "model", ...);
   ```

## 📄 License

This project is licensed under the MIT License - see the LICENSE file for details.

## 🔍 出處與致謝 (Credits)

- **原始專案**: [vosk-android-demo](https://github.com/alphacep/vosk-android-demo) by Alpha Cephei Inc.
- **核心引擎**: [Vosk API](https://alphacephei.com/vosk/)
- **改進內容**: 增加繁中轉譯、UI 改進、檔案選擇器支援等功能。
