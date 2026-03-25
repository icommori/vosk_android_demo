// Copyright 2019 Alpha Cephei Inc.
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
//       http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.

package org.vosk.demo;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.text.method.ScrollingMovementMethod;
import android.util.Log;
import android.widget.Button;
import android.widget.TextView;
import com.google.android.material.button.MaterialButton;

import org.json.JSONArray;
import org.vosk.LibVosk;
import org.vosk.LogLevel;
import org.vosk.Model;
import org.vosk.Recognizer;
import org.vosk.android.RecognitionListener;
import org.vosk.android.SpeechService;
import org.vosk.android.SpeechStreamService;
import org.vosk.android.StorageService;

import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;

import androidx.annotation.NonNull;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

public class VoskActivity extends AppCompatActivity implements
        RecognitionListener {

    static private final int STATE_START = 0;
    static private final int STATE_READY = 1;
    static private final int STATE_DONE = 2;
    static private final int STATE_FILE = 3;
    static private final int STATE_MIC = 4;

    /* Used to handle permission request */
    private static final int PERMISSIONS_REQUEST_RECORD_AUDIO = 1;
    private static final String TAG = "innocomm";

    private Model model;
    private SpeechService speechService;
    private SpeechStreamService speechStreamService;
    private TextView resultView;
    private String grammarJson;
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

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.main);

        // Setup layout
        resultView = findViewById(R.id.result_text);
        setUiState(STATE_START);

        findViewById(R.id.recognize_file).setOnClickListener(view -> recognizeFile());
        findViewById(R.id.recognize_mic).setOnClickListener(view -> recognizeMicrophone());
        MaterialButton pauseBtn = findViewById(R.id.pause);
        pauseBtn.addOnCheckedChangeListener((view, isChecked) -> {
            pauseBtn.setText(isChecked ? R.string.continueRecognition : R.string.pause);
            pause(isChecked);
        });

        findViewById(R.id.clear_btn).setOnClickListener(view -> {
            historyText.setLength(0);
            resultView.setText("");
        });

        LibVosk.setLogLevel(LogLevel.INFO);

        // 讀取自訂詞表
        /*InputStream grammarStream = null;
        try {
            grammarStream = getAssets().open("custom_grammar.json");
            byte[] grammarBytes = new byte[grammarStream.available()];
            grammarStream.read(grammarBytes);
            grammarJson = new String(grammarBytes, "UTF-8");
            Log.v(TAG,"grammarJson: "+grammarJson);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }*/
        //~

        // Check if user has given permission to record audio, init the model after permission is granted
        int permissionCheck = ContextCompat.checkSelfPermission(getApplicationContext(), Manifest.permission.RECORD_AUDIO);
        if (permissionCheck != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.RECORD_AUDIO}, PERMISSIONS_REQUEST_RECORD_AUDIO);
        } else {
            initModel();
        }
    }

    private void initModel() {
        StorageService.unpack(this, "model-small-cn-0.22", "model",
                (model) -> {
                    this.model = model;
                    setUiState(STATE_READY);
                },
                (exception) -> setErrorState("Failed to unpack the model" + exception.getMessage()));
    }


    @Override
    public void onRequestPermissionsResult(int requestCode,
                                           @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);

        if (requestCode == PERMISSIONS_REQUEST_RECORD_AUDIO) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                // Recognizer initialization is a time-consuming and it involves IO,
                // so we execute it in async task
                initModel();
            } else {
                finish();
            }
        }
    }

    @Override
    public void onDestroy() {
        super.onDestroy();

        if (speechService != null) {
            speechService.stop();
            speechService.shutdown();
        }

        if (speechStreamService != null) {
            speechStreamService.stop();
        }
    }

    private StringBuilder historyText = new StringBuilder();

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
                } catch (Exception e2) {
                    return text;
                }
            }
        }
        return text;
    }

    private String parseText(String hypothesis, String key) {
        try {
            org.json.JSONObject obj = new org.json.JSONObject(hypothesis);
            if (obj.has(key)) {
                return toTraditional(obj.getString(key).trim());
            }
        } catch (org.json.JSONException e) {
            // Not JSON
        }
        return "";
    }

    private void updateTextView(String partial) {
        String currentText = historyText.toString();
        String[] lines = currentText.split("\n");
        if (lines.length > 50) {
            historyText.setLength(0);
            for (int i = lines.length - 50; i < lines.length; i++) {
                if (!lines[i].trim().isEmpty()) {
                    historyText.append(lines[i]).append("\n");
                }
            }
        }

        String displayText = historyText.toString();
        if (partial != null && !partial.isEmpty()) {
            displayText += partial + " ...";
        }

        resultView.setText(displayText);

        resultView.post(() -> {
            if (resultView.getLayout() != null) {
                int scrollAmount = resultView.getLayout().getLineBottom(resultView.getLineCount() - 1) - resultView.getHeight() + resultView.getPaddingBottom();
                if (scrollAmount > 0) {
                    resultView.scrollTo(0, scrollAmount);
                } else {
                    resultView.scrollTo(0, 0);
                }
            }
        });
    }

    @Override
    public void onResult(String hypothesis) {
        String text = parseText(hypothesis, "text");
        if (!text.isEmpty()) {
            Log.v(TAG,"onResult "+text);
            String timeStamp = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(new java.util.Date());
            historyText.append("[").append(timeStamp).append("] ").append(text).append("\n");
        }
        updateTextView("");
    }

    @Override
    public void onFinalResult(String hypothesis) {
        String text = parseText(hypothesis, "text");
        if (!text.isEmpty()) {
            Log.v(TAG,"onFinalResult "+text);
            String timeStamp = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(new java.util.Date());
            historyText.append("[").append(timeStamp).append("] ").append(text).append("\n");
        }
        updateTextView("");
        setUiState(STATE_DONE);
        if (speechStreamService != null) {
            speechStreamService = null;
        }
    }

    @Override
    public void onPartialResult(String hypothesis) {
        String text = parseText(hypothesis, "partial");
        if (!text.isEmpty()) {
            //Log.v(TAG,"onPartialResult "+text);
            String timeStamp = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(new java.util.Date());
            updateTextView("[" + timeStamp + "] " + text);
        }
    }

    @Override
    public void onError(Exception e) {
        Log.v(TAG,"onError "+e.toString());
        setErrorState(e.getMessage());
    }

    @Override
    public void onTimeout() {
        Log.v(TAG,"onTimeout ");
        setUiState(STATE_DONE);
    }

    private void setUiState(int state) {
        switch (state) {
            case STATE_START:
                resultView.setText(R.string.preparing);
                resultView.setMovementMethod(new ScrollingMovementMethod());
                findViewById(R.id.recognize_file).setEnabled(false);
                findViewById(R.id.recognize_mic).setEnabled(false);
                findViewById(R.id.pause).setEnabled((false));
                break;
            case STATE_READY:
                resultView.setText(R.string.ready);
                ((Button) findViewById(R.id.recognize_mic)).setText(R.string.recognize_microphone);
                findViewById(R.id.recognize_file).setEnabled(true);
                findViewById(R.id.recognize_mic).setEnabled(true);
                findViewById(R.id.pause).setEnabled((false));
                break;
            case STATE_DONE:
                ((Button) findViewById(R.id.recognize_file)).setText(R.string.recognize_file);
                ((Button) findViewById(R.id.recognize_mic)).setText(R.string.recognize_microphone);
                findViewById(R.id.recognize_file).setEnabled(true);
                findViewById(R.id.recognize_mic).setEnabled(true);
                findViewById(R.id.pause).setEnabled((false));
                ((MaterialButton) findViewById(R.id.pause)).setChecked(false);
                break;
            case STATE_FILE:
                ((Button) findViewById(R.id.recognize_file)).setText(R.string.stop_file);
                resultView.setText(getString(R.string.starting));
                findViewById(R.id.recognize_mic).setEnabled(false);
                findViewById(R.id.recognize_file).setEnabled(true);
                findViewById(R.id.pause).setEnabled((false));
                break;
            case STATE_MIC:
                ((Button) findViewById(R.id.recognize_mic)).setText(R.string.stop_microphone);
                resultView.setText(getString(R.string.say_something));
                findViewById(R.id.recognize_file).setEnabled(false);
                findViewById(R.id.recognize_mic).setEnabled(true);
                findViewById(R.id.pause).setEnabled((true));
                break;
            default:
                throw new IllegalStateException("Unexpected value: " + state);
        }
    }

    private void setErrorState(String message) {
        resultView.setText(message);
        ((Button) findViewById(R.id.recognize_mic)).setText(R.string.recognize_microphone);
        findViewById(R.id.recognize_file).setEnabled(false);
        findViewById(R.id.recognize_mic).setEnabled(false);
    }

    private void recognizeFile() {
        if (speechStreamService != null) {
            setUiState(STATE_DONE);
            speechStreamService.stop();
            speechStreamService = null;
        } else {
            Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
            intent.setType("*/*"); // loosen restriction to prevent greyed out files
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
                    if (idx >= 0) {
                        result = cursor.getString(idx);
                    }
                }
            }
        }
        if (result == null) {
            result = uri.getPath();
            if (result != null) {
                int cut = result.lastIndexOf('/');
                if (cut != -1) {
                    result = result.substring(cut + 1);
                }
            }
        }
        return result != null ? result : "unknown_file";
    }

    private void startRecognizingFile(Uri uri) {
        Log.v(TAG,"startRecognizingFile");
        setUiState(STATE_FILE);
        
        historyText.append("\n載入檔案: ").append(getFileName(uri)).append("\n");
        updateTextView("");
        
        try {
            // Removed English grammar restriction to allow Chinese recognition
            Recognizer rec = new Recognizer(model, 16000.f);

            InputStream ais = getContentResolver().openInputStream(uri);
            if (ais == null) throw new IOException("Failed to open file");
            if (ais.skip(44) != 44) throw new IOException("File too short");

            speechStreamService = new SpeechStreamService(rec, ais, 16000);
            speechStreamService.start(this);
        } catch (IOException e) {
            setErrorState(e.getMessage());
        }
    }

    private void recognizeMicrophone() {
        if (speechService != null) {
            setUiState(STATE_DONE);
            speechService.stop();
            speechService = null;
        } else {
            setUiState(STATE_MIC);
            try {
                Recognizer rec = new Recognizer(model, 16000.0f);
                speechService = new SpeechService(rec, 16000.0f);
                speechService.startListening(this);
            } catch (IOException e) {
                setErrorState(e.getMessage());
            }
        }
    }


    private void pause(boolean checked) {
        if (speechService != null) {
            speechService.setPause(checked);
        }
    }

}
