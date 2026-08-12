package org.vosk.demo;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.net.Uri;
import android.os.Bundle;
import android.text.method.ScrollingMovementMethod;
import android.util.Log;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import org.vosk.LibVosk;
import org.vosk.LogLevel;
import org.vosk.Model;
import org.vosk.Recognizer;
import org.vosk.android.SpeechService;
import org.vosk.android.SpeechStreamService;
import org.vosk.android.StorageService;

import java.io.IOException;
import java.io.InputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

public class VoskActivity extends AppCompatActivity {

    static private final int STATE_START = 0;
    static private final int STATE_READY = 1;
    static private final int STATE_DONE = 2;
    static private final int STATE_FILE = 3;
    static private final int STATE_MIC = 4;

    private static final int PERMISSIONS_REQUEST_RECORD_AUDIO = 1;
    private static final int PERMISSIONS_REQUEST_CAMERA = 2;
    private static final String TAG = "innocomm";

    private static final String[] LANG_LABELS = {"English", "中文", "日本語"};
    private static final String[] MODEL_NAMES  = {"model-en-us", "model-small-cn-0.22", "model-small-ja-0.22"};
    private static final int DEFAULT_LANG_IDX  = 1; // 中文

    private Model model;
    private SpeechService speechService;
    private SpeechStreamService speechStreamService;
    private final ActivityResultLauncher<Intent> filePickerLauncher = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(),
            result -> {
                if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null) {
                    Uri uri = result.getData().getData();
                    startRecognizingFile(uri);
                } else {
                    setUiState(STATE_DONE);
                }
            });
    private TextView resultView;
    private Spinner languageSpinner;
    private UsbNativeAudioManager usbNativeAudioManager;
    private UsbDevice pendingUsbDevice;
    private String currentModelName = MODEL_NAMES[DEFAULT_LANG_IDX];
    private boolean isFirstReady = true;

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.main);

        resultView = findViewById(R.id.result_text);
        setUiState(STATE_START);

        // Language spinner
        languageSpinner = findViewById(R.id.language_spinner);
        ArrayAdapter<String> spinnerAdapter = new ArrayAdapter<>(this,
                R.layout.spinner_item, LANG_LABELS);
        spinnerAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        languageSpinner.setAdapter(spinnerAdapter);
        languageSpinner.setSelection(DEFAULT_LANG_IDX, false);
        languageSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, android.view.View view, int position, long id) {
                String selected = MODEL_NAMES[position];
                if (!selected.equals(currentModelName)) {
                    stopRecognition();
                    currentModelName = selected;
                    initModel();
                }
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });

        findViewById(R.id.recognize_file).setOnClickListener(view -> recognizeFile());
        findViewById(R.id.recognize_mic).setOnClickListener(view -> startRecognitionWithDeviceSelection());
        findViewById(R.id.pause).setOnClickListener(view -> pause(false));
        findViewById(R.id.clear_btn).setOnClickListener(view -> {
            historyText.setLength(0);
            resultView.setText("");
        });

        setupQrAndLogo();

        LibVosk.setLogLevel(LogLevel.INFO);

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.RECORD_AUDIO}, PERMISSIONS_REQUEST_RECORD_AUDIO);
        } else {
            initModel();
        }
    }

    private void setupQrAndLogo() {
        android.view.View qrLayout = findViewById(R.id.qrLogoLayout);
        qrLayout.post(() -> {
            int size = qrLayout.getWidth();
            if (size > 0) {
                android.graphics.Bitmap qrBitmap = QrCodeGenerator.generate("https://www.innocomm.com/", size);
                ((android.widget.ImageView) findViewById(R.id.ivQrCode)).setImageBitmap(qrBitmap);
            }
            ((android.widget.ImageView) findViewById(R.id.ivBottomLogo)).setImageResource(R.drawable.logo);
        });
    }

    private void initModel() {
        model = null;
        setUiState(STATE_START);
        appendStatus("Loading: " + currentModelName + " ...");
        languageSpinner.setEnabled(false);
        StorageService.unpack(this, currentModelName, "model",
                (m) -> {
                    this.model = m;
                    languageSpinner.setEnabled(true);
                    setUiState(STATE_READY);
                },
                (exception) -> {
                    languageSpinner.setEnabled(true);
                    setErrorState("Failed: " + exception.getMessage());
                });
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == PERMISSIONS_REQUEST_RECORD_AUDIO && grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            currentModelName = MODEL_NAMES[languageSpinner.getSelectedItemPosition()];
            initModel();
        } else if (requestCode == PERMISSIONS_REQUEST_CAMERA) {
            UsbDevice device = pendingUsbDevice;
            pendingUsbDevice = null;
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED && device != null) {
                startRecognitionWithUsbNative(device);
            } else {
                setErrorState("需要 CAMERA 權限才能向系統要求此 USB 裝置的存取權");
            }
        }
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        stopRecognition();
    }

    private void setErrorState(String message) {
        appendStatus("Error: " + message);
        runOnUiThread(() -> {
            ((Button) findViewById(R.id.recognize_mic)).setText(R.string.recognize_microphone);
            findViewById(R.id.recognize_file).setEnabled(true);
            findViewById(R.id.recognize_mic).setEnabled(true);
        });
    }

    private void setUiState(int state) {
        switch (state) {
            case STATE_START:
                resultView.setMovementMethod(new ScrollingMovementMethod());
                findViewById(R.id.recognize_file).setEnabled(false);
                findViewById(R.id.recognize_mic).setEnabled(false);
                break;
            case STATE_READY:
                if (isFirstReady) {
                    isFirstReady = false;
                    try {
                        String ver = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
                        appendStatus("v" + ver + " Ready");
                    } catch (android.content.pm.PackageManager.NameNotFoundException e) {
                        appendStatus(getString(R.string.ready));
                    }
                }
                ((Button) findViewById(R.id.recognize_file)).setText(R.string.recognize_file);
                ((Button) findViewById(R.id.recognize_mic)).setText(R.string.recognize_microphone);
                findViewById(R.id.recognize_file).setEnabled(true);
                findViewById(R.id.recognize_mic).setEnabled(true);
                break;
            case STATE_DONE:
                ((Button) findViewById(R.id.recognize_file)).setText(R.string.recognize_file);
                ((Button) findViewById(R.id.recognize_mic)).setText(R.string.recognize_microphone);
                findViewById(R.id.recognize_file).setEnabled(true);
                findViewById(R.id.recognize_mic).setEnabled(true);
                break;
            case STATE_FILE:
                ((Button) findViewById(R.id.recognize_file)).setText(R.string.stop_file);
                findViewById(R.id.recognize_file).setEnabled(true);
                findViewById(R.id.recognize_mic).setEnabled(false);
                break;
            case STATE_MIC:
                ((Button) findViewById(R.id.recognize_mic)).setText(R.string.stop_microphone);
                appendStatus(getString(R.string.say_something));
                findViewById(R.id.recognize_file).setEnabled(false);
                findViewById(R.id.recognize_mic).setEnabled(true);
                break;
            default:
                break;
        }
    }

    private void pause(boolean checked) {
        if (speechService != null) speechService.setPause(checked);
    }

    private void stopRecognition() {
        if (speechService != null) { speechService.stop(); speechService.shutdown(); speechService = null; }
        if (speechStreamService != null) { speechStreamService.stop(); speechStreamService = null; }
        if (usbNativeAudioManager != null) { usbNativeAudioManager.stop(); usbNativeAudioManager = null; }
        setUiState(STATE_READY);
    }

    private void startRecognitionWithDeviceSelection() {
        if (speechStreamService != null || speechService != null || usbNativeAudioManager != null) {
            stopRecognition();
            return;
        }

        final List<String> labels = new ArrayList<>();
        final List<UsbDevice> uvcDevices = new ArrayList<>();

        labels.add("Internal Microphone");
        uvcDevices.add(null);

        UsbManager usbManager = (UsbManager) getSystemService(USB_SERVICE);
        HashMap<String, UsbDevice> deviceList = usbManager.getDeviceList();
        for (UsbDevice device : deviceList.values()) {
            String name = (device.getProductName() != null) ? device.getProductName() : ("USB Device " + device.getVendorId());
            labels.add("Native USB Manager: " + name);
            uvcDevices.add(device);
        }

        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setTitle("Select Native USB Source");
        builder.setItems(labels.toArray(new String[0]), (dialog, which) -> {
            UsbDevice usbDevice = uvcDevices.get(which);
            if (usbDevice != null) {
                startRecognitionWithUsbNative(usbDevice);
            } else {
                startRecognitionWithInternalMic();
            }
        });
        builder.show();
    }

    private void startRecognitionWithInternalMic() {
        if (model == null) { initModel(); return; }
        try {
            Recognizer rec = new Recognizer(model, 16000.0f);
            speechService = new SpeechService(rec, 16000.0f);
            speechService.startListening(new RecognitionListenerAdapter());
            setUiState(STATE_MIC);
        } catch (IOException e) {
            setErrorState(e.getMessage());
        }
    }

    private void startRecognitionWithUsbNative(UsbDevice usbDev) {
        if (model == null) { initModel(); return; }

        // UVC 攝影機的麥克風:系統規定 App 必須先持有 CAMERA 執行階段權限,
        // 否則 UsbManager.requestPermission() 會被直接判定為拒絕,USB 權限對話框根本不會跳出來。
        if (UsbNativeAudioManager.isVideoClassDevice(usbDev)
                && ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            pendingUsbDevice = usbDev;
            ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.CAMERA}, PERMISSIONS_REQUEST_CAMERA);
            return;
        }

        appendStatus("Connecting to USB audio...");
        try {
            final PipedOutputStream pos = new PipedOutputStream();
            final PipedInputStream pis = new PipedInputStream(pos, 320000);

            usbNativeAudioManager = new UsbNativeAudioManager(this);
            usbNativeAudioManager.start(usbDev, new UsbNativeAudioManager.AudioDataListener() {
                private long totalBytes = 0;
                @Override
                public void onStarted() {
                    // USB 串流確定開起來後才啟動 Vosk,避免權限被拒時 UI 還顯示 "Say something"
                    runOnUiThread(() -> {
                        try {
                            Log.i(TAG, "Creating Recognizer...");
                            Recognizer rec = new Recognizer(model, 16000.0f);
                            speechStreamService = new SpeechStreamService(rec, pis, 16000);
                            speechStreamService.start(new RecognitionListenerAdapter());
                            setUiState(STATE_MIC);
                            Log.i(TAG, "Vosk started (USB native path)");
                        } catch (IOException e) {
                            Log.e(TAG, "start SpeechStreamService failed", e);
                            setErrorState(e.getMessage());
                        }
                    });
                }
                @Override
                public void onRawPcmReceived(byte[] data) {
                    if (data == null || data.length == 0) return;
                    try {
                        // 48k Mono -> 16k Mono: every 6 bytes (3 mono frames) → keep first 2 bytes
                        int step = 6;
                        int outSize = (data.length / step) * 2;
                        if (outSize > 0) {
                            byte[] out = new byte[outSize];
                            int oIdx = 0;
                            long sum = 0;
                            for (int i = 0; i + step <= data.length; i += step) {
                                out[oIdx++] = data[i];
                                out[oIdx++] = data[i + 1];
                                short sample = (short) ((data[i + 1] << 8) | (data[i] & 0xFF));
                                sum += Math.abs(sample);
                            }
                            pos.write(out, 0, oIdx);
                            totalBytes += oIdx;
                            if (totalBytes % 4000 < 512) {
                                int level = (oIdx > 0) ? (int) (sum / (oIdx / 2)) : 0;
                                //Log.i(TAG, "USB Feed: bytes=" + totalBytes + " level=" + level);
                            }
                        }
                    } catch (IOException e) {
                        Log.e(TAG, "Pipe write error", e);
                    }
                }
                @Override
                public void onError(String error) {
                    runOnUiThread(() -> {
                        if (usbNativeAudioManager != null) { usbNativeAudioManager.stop(); usbNativeAudioManager = null; }
                        setErrorState("USB Error: " + error);
                    });
                    try { pos.close(); } catch (IOException ignored) {}
                }
            });

        } catch (Exception e) {
            Log.e(TAG, "startRecognitionWithUsbNative failed", e);
            setErrorState(e.getMessage());
        }
    }

    private void recognizeFile() {
        if (speechStreamService != null) {
            setUiState(STATE_DONE);
            speechStreamService.stop();
            speechStreamService = null;
        } else {
            Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
            intent.setType("*/*");
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            filePickerLauncher.launch(intent);
        }
    }

    private String getFileName(Uri uri) {
        String result = null;
        if (uri.getScheme() != null && uri.getScheme().equals("content")) {
            try (android.database.Cursor cursor = getContentResolver().query(uri, null, null, null, null)) {
                if (cursor != null && cursor.moveToFirst()) {
                    int idx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                    if (idx >= 0) result = cursor.getString(idx);
                }
            }
        }
        if (result == null) {
            result = uri.getPath();
            if (result != null) {
                int cut = result.lastIndexOf('/');
                if (cut != -1) result = result.substring(cut + 1);
            }
        }
        return result != null ? result : "unknown_file";
    }

    private void startRecognizingFile(Uri uri) {
        if (model == null) { initModel(); return; }
        setUiState(STATE_FILE);
        historyText.append("\n載入檔案: ").append(getFileName(uri)).append("\n");
        updateTextView("");
        try {
            Recognizer rec = new Recognizer(model, 16000.f);
            InputStream ais = getContentResolver().openInputStream(uri);
            if (ais == null) throw new IOException("Failed to open file");
            if (ais.skip(44) != 44) throw new IOException("File too short");
            speechStreamService = new SpeechStreamService(rec, ais, 16000);
            speechStreamService.start(new RecognitionListenerAdapter());
        } catch (IOException e) {
            setErrorState(e.getMessage());
        }
    }

    private StringBuilder historyText = new StringBuilder();

    private void appendStatus(String message) {
        String ts = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(new java.util.Date());
        historyText.append("[").append(ts).append("] ").append(message).append("\n");
        runOnUiThread(() -> updateTextView(null));
    }

    private String toTraditional(String text) {
        if (text == null || text.isEmpty()) return text;
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            try {
                android.icu.text.Transliterator t = android.icu.text.Transliterator.getInstance("Hans-Hant");
                return t.transliterate(text);
            } catch (Exception e) {
                try {
                    android.icu.text.Transliterator t = android.icu.text.Transliterator.getInstance("Simplified-Traditional");
                    return t.transliterate(text);
                } catch (Exception e2) { return text; }
            }
        }
        return text;
    }

    private String parseText(String hypothesis, String key) {
        try {
            org.json.JSONObject obj = new org.json.JSONObject(hypothesis);
            if (obj.has(key)) return toTraditional(obj.getString(key).trim());
        } catch (org.json.JSONException e) {}
        return "";
    }

    private void updateTextView(String partial) {
        String currentText = historyText.toString();
        String[] lines = currentText.split("\n");
        if (lines.length > 50) {
            historyText.setLength(0);
            for (int i = lines.length - 50; i < lines.length; i++) {
                if (!lines[i].trim().isEmpty()) historyText.append(lines[i]).append("\n");
            }
        }
        String displayText = historyText.toString();
        if (partial != null && !partial.isEmpty()) displayText += partial + " ...";
        resultView.setText(displayText);
        resultView.post(() -> {
            if (resultView.getLayout() != null) {
                int scrollAmount = resultView.getLayout().getLineBottom(resultView.getLineCount() - 1)
                    - resultView.getHeight() + resultView.getPaddingBottom();
                resultView.scrollTo(0, scrollAmount > 0 ? scrollAmount : 0);
            }
        });
    }

    private class RecognitionListenerAdapter implements org.vosk.android.RecognitionListener {
        @Override
        public void onPartialResult(String hypothesis) {
            //Log.d(TAG, "onPartialResult: " + hypothesis);
            String partial = parseText(hypothesis, "partial");
            String ts = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(new java.util.Date());
            runOnUiThread(() -> updateTextView("[" + ts + "] " + partial));
        }
        @Override
        public void onResult(String hypothesis) {
            Log.d(TAG, "onResult: " + hypothesis);
            String text = parseText(hypothesis, "text");
            if (!text.isEmpty()) {
                String ts = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(new java.util.Date());
                historyText.append("[").append(ts).append("] ").append(text).append("\n");
                runOnUiThread(() -> updateTextView(null));
            }
        }
        @Override
        public void onFinalResult(String hypothesis) {
            String text = parseText(hypothesis, "text");
            if (!text.isEmpty()) {
                String ts = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(new java.util.Date());
                historyText.append("[").append(ts).append("] ").append(text).append("\n");
                runOnUiThread(() -> updateTextView(null));
            }
            speechStreamService = null;
            setUiState(STATE_DONE);
        }
        @Override
        public void onError(Exception exception) { setErrorState(exception.getMessage()); }
        @Override
        public void onTimeout() { setUiState(STATE_DONE); }
    }
}
