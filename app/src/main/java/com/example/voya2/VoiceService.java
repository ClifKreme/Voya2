package com.example.voya2;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.util.Log;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Locale;

public class VoiceService extends Service {

    private static final String TAG = "VoiceService";
    private static final String CHANNEL_ID = "voya_channel";

    private SpeechRecognizer speechRecognizer;
    private Intent speechIntent;
    private TextToSpeech tts;

    private boolean waitingForCommand = false;

    // 🇵🇭 Current detected PH language
    private String currentSpeechLanguage = "en-PH";

    private Handler mainHandler;
    private Handler restartHandler;

    private static final int PASSIVE_DELAY = 100;

    private static final String UTTERANCE_RESTART = "restart_listening";
    private static final String UTTERANCE_NORMAL = "normal_speech";

    @Override
    public void onCreate() {
        super.onCreate();

        mainHandler = new Handler(getMainLooper());
        restartHandler = new Handler();

        createNotification();
        initTTS();
        initSpeechRecognizer();

        startListening();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {

        if (intent != null && intent.hasExtra("result")) {
            String result = intent.getStringExtra("result");

            if (speechRecognizer != null) {
                speechRecognizer.cancel();
            }

            waitingForCommand = false;
            speakWithRestart(result);
        }

        return START_STICKY;
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    // =======================
    // TEXT TO SPEECH
    // =======================
    private void initTTS() {
        tts = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS) {

                setPhilippineTtsLanguage("en-PH");

                tts.setSpeechRate(0.9f);
                tts.setPitch(1.0f);

                tts.setOnUtteranceProgressListener(
                        new UtteranceProgressListener() {

                            @Override
                            public void onStart(String utteranceId) {}

                            @Override
                            public void onDone(String utteranceId) {
                                if (UTTERANCE_RESTART.equals(utteranceId)) {
                                    restartHandler.postDelayed(
                                            VoiceService.this::startListening,
                                            300
                                    );
                                }
                            }

                            @Override
                            public void onError(String utteranceId) {
                                if (UTTERANCE_RESTART.equals(utteranceId)) {
                                    restartHandler.postDelayed(
                                            VoiceService.this::startListening,
                                            100
                                    );
                                }
                            }
                        }
                );

                speak("Voya is ready.");
            }
        });
    }

    private void speak(String text) {
        if (tts == null || text == null || text.trim().isEmpty()) return;

        HashMap<String, String> params = new HashMap<>();
        params.put(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, UTTERANCE_NORMAL);
        tts.speak(text.trim(), TextToSpeech.QUEUE_FLUSH, params);
    }

    private void speakWithRestart(String text) {
        if (tts == null || text == null || text.trim().isEmpty()) return;

        HashMap<String, String> params = new HashMap<>();
        params.put(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, UTTERANCE_RESTART);
        tts.speak(text.trim(), TextToSpeech.QUEUE_FLUSH, params);
    }

    // =======================
    // SPEECH RECOGNIZER
    // =======================
    private void initSpeechRecognizer() {
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this);

        speechIntent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        speechIntent.putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
        );
        speechIntent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault());
        speechIntent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false);

        speechRecognizer.setRecognitionListener(new RecognitionListener() {

            @Override public void onReadyForSpeech(android.os.Bundle params) {}
            @Override public void onBeginningOfSpeech() {}
            @Override public void onRmsChanged(float rmsdB) {}
            @Override public void onBufferReceived(byte[] buffer) {}
            @Override
            public void onEndOfSpeech() {
                restartHandler.postDelayed(
                        VoiceService.this::startListening,
                        PASSIVE_DELAY
                );
            }

            @Override
            public void onError(int error) {
                restartHandler.postDelayed(
                        VoiceService.this::startListening,
                        PASSIVE_DELAY
                );
            }

            @Override
            public void onResults(android.os.Bundle results) {

                ArrayList<String> matches =
                        results.getStringArrayList(
                                SpeechRecognizer.RESULTS_RECOGNITION
                        );

                if (matches != null && !matches.isEmpty()) {

                    String recognized = matches.get(0).toLowerCase();
                    Log.d(TAG, "Recognized: " + recognized);

                    // 🔥 Detect PH language
                    currentSpeechLanguage =
                            detectPhilippineLanguageFromText(recognized);

                    // 🔊 Sync TTS language
                    setPhilippineTtsLanguage(currentSpeechLanguage);

                    handleSpeech(recognized);

                } else {
                    restartHandler.postDelayed(
                            VoiceService.this::startListening,
                            PASSIVE_DELAY
                    );
                }
            }

            @Override public void onPartialResults(android.os.Bundle partialResults) {}
            @Override public void onEvent(int eventType, android.os.Bundle params) {}
        });
    }

    private void startListening() {
        restartHandler.removeCallbacksAndMessages(null);

        if (speechRecognizer != null) {
            try {
                speechRecognizer.cancel(); // 🔥 REQUIRED
                speechRecognizer.startListening(speechIntent);
            } catch (Exception e) {
                restartHandler.postDelayed(
                        VoiceService.this::startListening,
                        3000
                );
            }
        }
    }

    // =======================
    // COMMAND HANDLING
    // =======================
    private void handleSpeech(String text) {

        // Wake word
        if (text.contains("voya") && !waitingForCommand) {
            waitingForCommand = true;
            speak("Yes?");
            restartHandler.postDelayed(this::startListening, 1000);
            return;
        }

        // Command mode
        if (waitingForCommand) {
            waitingForCommand = false;

            new Thread(() -> {

                String response =
                        CommandProcessor.processCommand(
                                VoiceService.this,
                                text,
                                currentSpeechLanguage
                        );

                mainHandler.post(() -> {

                    if ("__OPEN_CAMERA__".equals(response)) {

                        if (speechRecognizer != null)
                            speechRecognizer.cancel();

                        speak("Wait, I'll take a look.");

                        mainHandler.postDelayed(() -> {
                            Intent i = new Intent(
                                    VoiceService.this,
                                    CameraLaunchActivity.class
                            );
                            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                            startActivity(i);
                        }, 500);

                    } else if (response != null && !response.trim().isEmpty()) {
                        speakWithRestart(response);
                    } else {
                        // 🔥 SAFETY RESTART
                        restartHandler.postDelayed(
                                VoiceService.this::startListening,
                                PASSIVE_DELAY
                        );
                    }
                });

            }).start();

            return;
        }

        // 🔥 CRITICAL: passive listening MUST restart
        restartHandler.postDelayed(
                VoiceService.this::startListening,
                PASSIVE_DELAY
        );
    }


    // =======================
    // 🇵🇭 LANGUAGE DETECTION
    // =======================
    private String detectPhilippineLanguageFromText(String text) {
        if (text == null) return "en-PH";

        // Hiligaynon / Ilonggo
        if (text.matches(".*\\b(gid|wala|mayu|diin|sin-o|subong|namit)\\b.*")) {
            return "hil-PH";
        }

        // Cebuano / Bisaya
        if (text.matches(".*\\b(unsa|asa|kaayo|ayo|lagi|wala)\\b.*")) {
            return "ceb-PH";
        }

        // Filipino / Tagalog
        if (text.matches(".*\\b(ano|saan|ngayon|kamusta|wala|dito)\\b.*")) {
            return "fil-PH";
        }

        return "en-PH";
    }

    private void setPhilippineTtsLanguage(String langCode) {
        if (tts == null) return;

        Locale locale = Locale.forLanguageTag(langCode);
        int result = tts.setLanguage(locale);

        if (result == TextToSpeech.LANG_MISSING_DATA ||
                result == TextToSpeech.LANG_NOT_SUPPORTED) {

            tts.setLanguage(Locale.forLanguageTag("en-PH"));
        }
    }

    // =======================
    // NOTIFICATION
    // =======================
    private void createNotification() {

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel =
                    new NotificationChannel(
                            CHANNEL_ID,
                            "Voya Assistant",
                            NotificationManager.IMPORTANCE_LOW
                    );

            channel.setSound(null, null);
            getSystemService(NotificationManager.class)
                    .createNotificationChannel(channel);
        }

        NotificationCompat.Builder builder =
                new NotificationCompat.Builder(this, CHANNEL_ID)
                        .setContentTitle("Voya Assistant")
                        .setContentText("Active – Say \"Voya\"")
                        .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                        .setOngoing(true)
                        .setSound(null);

        startForeground(1, builder.build());
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (speechRecognizer != null) speechRecognizer.destroy();
        if (tts != null) tts.shutdown();
        if (restartHandler != null)
            restartHandler.removeCallbacksAndMessages(null);
    }
}
