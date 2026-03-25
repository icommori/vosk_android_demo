#!/usr/bin/env python3
# -*- coding: utf-8 -*-

import os
import asyncio
import edge_tts
import subprocess
import shutil

# --- 設定區 ---
OUTPUT_FILE = "all_commands_merged.wav"
SILENCE_SEC = 3  # 間隔 3 秒
VOICE = "zh-TW-HsiaoYuNeural"
#"zh-TW-HsiaoChenNeural"
#"zh-TW-HsiaoYuNeural"
#"zh-TW-YunJheNeural"

COMMANDS2 = [
    "開始語音辨識測試",
    "向上移動",
    "向下移動",
    "向左轉彎",
    "向右轉彎",
    "啟動馬達",
    "停止所有動作",
    "回傳目前座標",
    "測試結束"
]

COMMANDS1 = [
    "開始語音辨識測試",
    "大麥克套餐一份",
    "麥香鷄套餐兩份",
    "可樂三杯",
    "雞塊四份",
    "辣味麥脆鷄腿五份",
    "薯條大的",
    "玉米濃湯八杯",
    "測試結束"
]
COMMANDS = [
"你好", "謝謝", "再見", "摩托車"]

async def main():
    print(f"--- 任務開始：使用 Edge TTS + FFmpeg 整合 ---")
    
    temp_dir = "temp_bits"
    if os.path.exists(temp_dir):
        shutil.rmtree(temp_dir)
    os.makedirs(temp_dir)

    file_list_path = os.path.join(temp_dir, "input_list.txt")
    
    # 建立一個 3 秒的靜音檔
    silence_wav = os.path.join(temp_dir, "silence.wav")
    subprocess.run([
        'ffmpeg', '-y', '-f', 'lavfi', '-i', 
        f'anullsrc=r=16000:cl=mono', '-t', str(SILENCE_SEC), 
        silence_wav
    ], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)

    try:
        with open(file_list_path, "w") as f_list:
            for i, text in enumerate(COMMANDS):
                print(f"[{i+1}/{len(COMMANDS)}] 正在合成: {text}")
                temp_mp3 = os.path.join(temp_dir, f"bit_{i}.mp3")
                temp_wav = os.path.join(temp_dir, f"bit_{i}.wav")
                
                # 1. Edge TTS 合成 MP3
                communicate = edge_tts.Communicate(text, VOICE)
                await communicate.save(temp_mp3)

                # 2. 將 MP3 轉為標準 16k Mono WAV (避開 pydub JSON 錯誤)
                subprocess.run([
                    'ffmpeg', '-y', '-i', temp_mp3, 
                    '-ar', '16000', '-ac', '1', temp_wav
                ], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)

                # 3. 寫入清單 (語音檔 + 靜音檔)
                f_list.write(f"file '{os.path.abspath(temp_wav)}'\n")
                f_list.write(f"file '{os.path.abspath(silence_wav)}'\n")

        # 4. 使用 FFmpeg 的 concat 功能合併所有檔案
        print("\n正在合併音訊並輸出最終檔案...")
        subprocess.run([
            'ffmpeg', '-y', '-f', 'concat', '-safe', '0', 
            '-i', file_list_path, '-c', 'copy', OUTPUT_FILE
        ], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)

        print("-" * 40)
        print(f"✅ 成功！完整音檔已儲存至: {os.path.abspath(OUTPUT_FILE)}")
        print(f"規格: 16000Hz, Mono, 16-bit WAV, 每段間隔 {SILENCE_SEC} 秒")
        print("-" * 40)

    except Exception as e:
        print(f"\n[嚴重錯誤]: {e}")
    finally:
        if os.path.exists(temp_dir):
            shutil.rmtree(temp_dir)
            print("清理暫存檔完成。")

if __name__ == "__main__":
    asyncio.run(main())
