package com.example.voya2;

import android.Manifest;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import java.util.Locale;

/**
 * Main persistent activity for Voya blind assistant
 * - Stays visible in foreground
 * - Large, high-contrast UI for low-vision users
 * - Manages camera launches
 * - Provides audio feedback
 */
public class MainActivity extends AppCompatActivity {

    private static final int PERMISSIONS_REQUEST = 100;
    private static final String[] REQUIRED_PERMISSIONS = {
            Manifest.permission.CAMERA,
            Manifest.permission.RECORD_AUDIO
    };

    private TextView statusText;
    private TextView instructionText;
    private View listeningIndicator;
    private TextToSpeech tts;
    private Handler mainHandler;

    private BroadcastReceiver cameraReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();

            if ("VOYA_OPEN_CAMERA".equals(action)) {
                openCamera();
            } else if ("VOYA_UPDATE_STATUS".equals(action)) {
                String status = intent.getStringExtra("status");
                updateStatus(status);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        // Keep screen on and show over lock screen
        getWindow().addFlags(
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON |
                        WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED |
                        WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
        );

        mainHandler = new Handler(Looper.getMainLooper());

        statusText = findViewById(R.id.statusText);
        instructionText = findViewById(R.id.instructionText);
        listeningIndicator = findViewById(R.id.listeningIndicator);

        // Initialize TTS for audio feedback
        initTTS();

        // Register broadcast receiver for camera requests
        IntentFilter filter = new IntentFilter();
        filter.addAction("VOYA_OPEN_CAMERA");
        filter.addAction("VOYA_UPDATE_STATUS");

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(cameraReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(cameraReceiver, filter);
        }

        // Check permissions
        if (hasAllPermissions()) {
            startVoiceService();
        } else {
            requestPermissions();
        }

        // Tap anywhere to hear instructions
        findViewById(R.id.mainLayout).setOnClickListener(v ->
                speakInstructions()
        );
    }

    private void initTTS() {
        tts = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS) {
                tts.setLanguage(Locale.forLanguageTag("en-PH"));
                tts.setSpeechRate(0.9f);

                // Welcome message
                mainHandler.postDelayed(() ->
                                speak("Voya is starting. Tap the screen to hear instructions."),
                        1000
                );
            }
        });
    }

    private void speak(String text) {
        if (tts != null && text != null) {
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, null);
        }
    }

    private void speakInstructions() {
        String instructions =
                "Voya is your voice assistant. " +
                        "Say Voya, then give a command. " +
                        "Try asking: What's in front of me? " +
                        "Or: What time is it?";

        speak(instructions);
        updateStatus("Instructions spoken");
    }

    private boolean hasAllPermissions() {
        for (String permission : REQUIRED_PERMISSIONS) {
            if (ContextCompat.checkSelfPermission(this, permission)
                    != PackageManager.PERMISSION_GRANTED) {
                return false;
            }
        }
        return true;
    }

    private void requestPermissions() {
        speak("Voya needs camera and microphone permissions. Please allow them.");
        updateStatus("Requesting permissions...");

        ActivityCompat.requestPermissions(
                this,
                REQUIRED_PERMISSIONS,
                PERMISSIONS_REQUEST
        );
    }

    @Override
    public void onRequestPermissionsResult(
            int requestCode,
            String[] permissions,
            int[] grantResults) {

        super.onRequestPermissionsResult(requestCode, permissions, grantResults);

        if (requestCode == PERMISSIONS_REQUEST) {
            if (hasAllPermissions()) {
                speak("Permissions granted. Starting Voya.");
                startVoiceService();
            } else {
                speak("Permissions denied. Voya cannot work without them.");
                updateStatus("Permissions required");
            }
        }
    }

    private void startVoiceService() {
        Intent serviceIntent = new Intent(this, VoiceService.class);
        ContextCompat.startForegroundService(this, serviceIntent);

        updateStatus("Voya is listening");
        speak("Voya is ready. Say Voya to start.");
    }

    private void openCamera() {
        mainHandler.post(() -> {
            updateStatus("Opening camera...");

            Intent intent = new Intent(this, ObjectDetectionActivity.class);
            startActivityForResult(intent, 200);
        });
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        if (requestCode == 200) {
            // Camera activity returned
            updateStatus("Camera closed - Listening again");
        }
    }

    private void updateStatus(String status) {
        mainHandler.post(() -> {
            statusText.setText(status);
            instructionText.setText("Say 'Voya' to give a command\nTap screen for instructions");
        });
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();

        if (tts != null) {
            tts.shutdown();
        }

        try {
            unregisterReceiver(cameraReceiver);
        } catch (Exception e) {
            // Already unregistered
        }
    }


    }
