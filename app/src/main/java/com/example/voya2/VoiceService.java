package com.example.voya2;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.util.Log;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import org.vosk.Model;
import org.vosk.Recognizer;
import org.vosk.android.SpeechService;
import org.vosk.android.StorageService;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Locale;

public class VoiceService extends Service {

    private static final String TAG = "VoiceService";
    private static final String CHANNEL_ID = "voya_channel";

    // Vosk for wake word detection (offline)
    private Model voskModel;
    private SpeechService voskSpeechService;
    
    // Google SpeechRecognizer for commands (online)
    private SpeechRecognizer googleSpeechRecognizer;
    private Intent googleSpeechIntent;
    
    private TextToSpeech tts;

    private boolean waitingForCommand = false;
    private boolean isListeningVosk = false;
    private boolean isListeningGoogle = false;
    
    private String currentSpeechLanguage = "en-PH";

    private Handler mainHandler;
    private Handler restartHandler;

    private static final String UTTERANCE_RESTART = "restart_listening";
    private static final String UTTERANCE_NORMAL = "normal_speech";

    @Override
    public void onCreate() {
        super.onCreate();

        mainHandler = new Handler(getMainLooper());
        restartHandler = new Handler();

        createNotification();
        initTTS();
        initVoskModel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && intent.hasExtra("result")) {
            String result = intent.getStringExtra("result");

            if (googleSpeechRecognizer != null) {
                googleSpeechRecognizer.cancel();
                isListeningGoogle = false;
            }

            waitingForCommand = false;
            speakWithRestart(result);
        }

        // Return START_STICKY so service restarts if killed
        return START_STICKY;
    }
    
    @Override
    public void onTaskRemoved(Intent rootIntent) {
        Log.d(TAG, "Task removed - restarting service");
        
        // Restart the service
        Intent restartServiceIntent = new Intent(getApplicationContext(), this.getClass());
        restartServiceIntent.setPackage(getPackageName());
        android.app.PendingIntent restartServicePendingIntent = 
            android.app.PendingIntent.getService(
                getApplicationContext(), 
                1, 
                restartServiceIntent, 
                android.app.PendingIntent.FLAG_ONE_SHOT | android.app.PendingIntent.FLAG_IMMUTABLE
            );
        
        android.app.AlarmManager alarmService = 
            (android.app.AlarmManager) getApplicationContext().getSystemService(Context.ALARM_SERVICE);
        
        if (alarmService != null) {
            alarmService.set(
                android.app.AlarmManager.ELAPSED_REALTIME,
                android.os.SystemClock.elapsedRealtime() + 1000,
                restartServicePendingIntent
            );
        }
        
        super.onTaskRemoved(rootIntent);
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
                
                // Log available languages for debugging
                logAvailableTtsLanguages();

                tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    @Override
                    public void onStart(String utteranceId) {
                        Log.d(TAG, "TTS started: " + utteranceId);
                    }

                    @Override
                    public void onDone(String utteranceId) {
                        Log.d(TAG, "TTS done: " + utteranceId);
                        if (UTTERANCE_RESTART.equals(utteranceId)) {
                            restartHandler.postDelayed(
                                VoiceService.this::startVoskListening,
                                400
                            );
                        }
                    }

                    @Override
                    public void onError(String utteranceId) {
                        Log.e(TAG, "TTS error: " + utteranceId);
                        if (UTTERANCE_RESTART.equals(utteranceId)) {
                            restartHandler.postDelayed(
                                VoiceService.this::startVoskListening,
                                400
                            );
                        }
                    }
                });

                speak("Voya is ready.");
            } else {
                Log.e(TAG, "TTS initialization failed");
            }
        });
    }
    
    private void logAvailableTtsLanguages() {
        if (tts == null) return;
        
        Log.d(TAG, "=== Available TTS Languages ===");
        
        String[] testLanguages = {"en-PH", "en-US", "fil-PH", "tl-PH", "ceb-PH", "hil-PH"};
        
        for (String langCode : testLanguages) {
            Locale locale = Locale.forLanguageTag(langCode);
            int result = tts.isLanguageAvailable(locale);
            Log.d(TAG, langCode + ": " + getTtsResultText(result));
        }
        
        Log.d(TAG, "==============================");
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
    // VOSK INITIALIZATION (OFFLINE WAKE WORD)
    // =======================
    private void initVoskModel() {
        StorageService.unpack(this, "vosk-model", "model",
            (model) -> {
                this.voskModel = model;
                Log.d(TAG, "Vosk model loaded successfully");
                startVoskListening();
            },
            (exception) -> {
                Log.e(TAG, "Failed to unpack Vosk model", exception);
                speak("Voice model loading failed.");
            });
    }

    private void startVoskListening() {
        if (voskModel == null) {
            Log.e(TAG, "Vosk model not loaded yet");
            return;
        }

        if (isListeningVosk) {
            Log.d(TAG, "Vosk already listening");
            return;
        }

        try {
            Recognizer recognizer = new Recognizer(voskModel, 16000.0f);
            
            voskSpeechService = new SpeechService(recognizer, 16000.0f);
            
            voskSpeechService.startListening(new org.vosk.android.RecognitionListener() {
                @Override
                public void onPartialResult(String hypothesis) {
                    try {
                        JSONObject json = new JSONObject(hypothesis);
                        String partial = json.optString("partial", "").toLowerCase();
                        
                        if (!partial.isEmpty()) {
                            Log.d(TAG, "Vosk partial: " + partial);
                            
                            // Check for wake word with fuzzy matching
                            if (matchesWakeWord(partial) && !waitingForCommand) {
                                Log.d(TAG, "✅ Wake word detected offline!");
                                onWakeWordDetected();
                            }
                        }
                    } catch (Exception e) {
                        Log.e(TAG, "Error parsing Vosk partial result", e);
                    }
                }

                @Override
                public void onResult(String hypothesis) {
                    try {
                        JSONObject json = new JSONObject(hypothesis);
                        String text = json.optString("text", "").toLowerCase();
                        
                        if (!text.isEmpty()) {
                            Log.d(TAG, "Vosk result: " + text);
                            
                            // Check for wake word with fuzzy matching
                            if (matchesWakeWord(text) && !waitingForCommand) {
                                Log.d(TAG, "✅ Wake word detected offline!");
                                onWakeWordDetected();
                            }
                        }
                    } catch (Exception e) {
                        Log.e(TAG, "Error parsing Vosk result", e);
                    }
                }

                @Override
                public void onFinalResult(String hypothesis) {
                    Log.d(TAG, "Vosk final: " + hypothesis);
                }

                @Override
                public void onError(Exception e) {
                    Log.e(TAG, "Vosk error", e);
                    isListeningVosk = false;
                    
                    // Restart Vosk after error
                    restartHandler.postDelayed(
                        VoiceService.this::startVoskListening,
                        500
                    );
                }

                @Override
                public void onTimeout() {
                    Log.d(TAG, "Vosk timeout");
                }
            });
            
            isListeningVosk = true;
            Log.d(TAG, "Vosk listening started (offline wake word detection)");
            
        } catch (IOException e) {
            Log.e(TAG, "Failed to start Vosk", e);
            isListeningVosk = false;
        }
    }

    private void stopVoskListening() {
        if (voskSpeechService != null) {
            try {
                voskSpeechService.stop();
                voskSpeechService.shutdown();
                voskSpeechService = null;
            } catch (Exception e) {
                Log.e(TAG, "Error stopping Vosk", e);
            }
        }
        isListeningVosk = false;
    }
    
    // =======================
    // WAKE WORD FUZZY MATCHING
    // =======================
    private boolean matchesWakeWord(String text) {
        if (text == null || text.isEmpty()) return false;
        
        text = text.toLowerCase().trim();
        
        // Exact match
        if (text.contains("voya")) return true;
        
        // Common misrecognitions
        String[] variations = {
            "via",      // most common
            "voia",
            "boya",
            "boia",
            "boyer",    // new variation
            "vaya",
            "vaia",
            "voila",
            "voyah",
            "voy a",
            "boy a",
            "vo ya",
            "boye",
            "voye"
        };
        
        for (String variation : variations) {
            if (text.contains(variation)) {
                Log.d(TAG, "Wake word variation detected: " + variation);
                return true;
            }
        }
        
        // Fuzzy match using Levenshtein distance (allows 1-2 char difference)
        String[] words = text.split("\\s+");
        for (String word : words) {
            int distance = levenshteinDistance(word, "voya");
            if (distance <= 2) {  // Increased tolerance to 2 characters
                Log.d(TAG, "Wake word fuzzy match: " + word + " (distance: " + distance + ")");
                return true;
            }
        }
        
        return false;
    }
    
    // Calculate edit distance between two strings
    private int levenshteinDistance(String s1, String s2) {
        int len1 = s1.length();
        int len2 = s2.length();
        
        int[][] dp = new int[len1 + 1][len2 + 1];
        
        for (int i = 0; i <= len1; i++) {
            dp[i][0] = i;
        }
        
        for (int j = 0; j <= len2; j++) {
            dp[0][j] = j;
        }
        
        for (int i = 1; i <= len1; i++) {
            for (int j = 1; j <= len2; j++) {
                int cost = (s1.charAt(i - 1) == s2.charAt(j - 1)) ? 0 : 1;
                dp[i][j] = Math.min(
                    Math.min(dp[i - 1][j] + 1, dp[i][j - 1] + 1),
                    dp[i - 1][j - 1] + cost
                );
            }
        }
        
        return dp[len1][len2];
    }
    
    // =======================
    // VOSK COMMAND LISTENING (OFFLINE)
    // =======================
    private void startVoskCommandListening() {
        if (voskModel == null) {
            Log.e(TAG, "Vosk model not loaded");
            waitingForCommand = false;
            startVoskListening();
            return;
        }

        try {
            Recognizer recognizer = new Recognizer(voskModel, 16000.0f);
            voskSpeechService = new SpeechService(recognizer, 16000.0f);
            
            // Set a timeout for command listening
            final Handler timeoutHandler = new Handler();
            timeoutHandler.postDelayed(() -> {
                if (waitingForCommand) {
                    Log.d(TAG, "Command timeout");
                    speak("I didn't hear anything.");
                    waitingForCommand = false;
                    stopVoskListening();
                    startVoskListening();
                }
            }, 5000); // 5 second timeout
            
            voskSpeechService.startListening(new org.vosk.android.RecognitionListener() {
                @Override
                public void onPartialResult(String hypothesis) {
                    try {
                        JSONObject json = new JSONObject(hypothesis);
                        String partial = json.optString("partial", "").toLowerCase();
                        
                        if (!partial.isEmpty()) {
                            Log.d(TAG, "Vosk command partial: " + partial);
                        }
                    } catch (Exception e) {
                        Log.e(TAG, "Error parsing Vosk partial", e);
                    }
                }

                @Override
                public void onResult(String hypothesis) {
                    try {
                        JSONObject json = new JSONObject(hypothesis);
                        String text = json.optString("text", "").toLowerCase().trim();
                        
                        if (!text.isEmpty() && waitingForCommand) {
                            Log.d(TAG, "✅ Vosk command recognized: " + text);
                            
                            timeoutHandler.removeCallbacksAndMessages(null);
                            stopVoskListening();
                            
                            currentSpeechLanguage = detectPhilippineLanguageFromText(text);
                            setPhilippineTtsLanguage(currentSpeechLanguage);
                            
                            handleCommand(text);
                        }
                    } catch (Exception e) {
                        Log.e(TAG, "Error parsing Vosk result", e);
                    }
                }

                @Override
                public void onFinalResult(String hypothesis) {
                    Log.d(TAG, "Vosk command final: " + hypothesis);
                    timeoutHandler.removeCallbacksAndMessages(null);
                }

                @Override
                public void onError(Exception e) {
                    Log.e(TAG, "Vosk command error", e);
                    timeoutHandler.removeCallbacksAndMessages(null);
                    
                    if (waitingForCommand) {
                        speak("Sorry, I had trouble hearing you.");
                        waitingForCommand = false;
                    }
                    
                    restartHandler.postDelayed(
                        VoiceService.this::startVoskListening,
                        500
                    );
                }

                @Override
                public void onTimeout() {
                    Log.d(TAG, "Vosk command timeout");
                    timeoutHandler.removeCallbacksAndMessages(null);
                }
            });
            
            Log.d(TAG, "Vosk command listening started (offline mode)");
            
        } catch (IOException e) {
            Log.e(TAG, "Failed to start Vosk command listening", e);
            speak("Sorry, I had trouble starting.");
            waitingForCommand = false;
            startVoskListening();
        }
    }

    // =======================
    // WAKE WORD DETECTED
    // =======================
    private void onWakeWordDetected() {
        waitingForCommand = true;
        
        // Stop Vosk temporarily
        stopVoskListening();
        
        speak("Yes?");
        
        // Check if online - use Google for better accuracy, otherwise use Vosk
        if (isNetworkAvailable()) {
            Log.d(TAG, "Online - using Google for command");
            mainHandler.postDelayed(this::startGoogleListening, 500);
        } else {
            Log.d(TAG, "Offline - using Vosk for command");
            mainHandler.postDelayed(this::startVoskCommandListening, 500);
        }
    }
    
    private boolean isNetworkAvailable() {
        try {
            android.net.ConnectivityManager cm = 
                (android.net.ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            android.net.NetworkInfo activeNetwork = cm.getActiveNetworkInfo();
            return activeNetwork != null && activeNetwork.isConnectedOrConnecting();
        } catch (Exception e) {
            Log.e(TAG, "Error checking network", e);
            return false;
        }
    }

    // =======================
    // GOOGLE SPEECH RECOGNIZER (ONLINE COMMANDS)
    // =======================
    private void initGoogleSpeechRecognizer() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            Log.e(TAG, "Google Speech recognition not available!");
            return;
        }

        googleSpeechRecognizer = SpeechRecognizer.createSpeechRecognizer(this);

        googleSpeechIntent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        googleSpeechIntent.putExtra(
            RecognizerIntent.EXTRA_LANGUAGE_MODEL,
            RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
        );
        googleSpeechIntent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US");
        googleSpeechIntent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        googleSpeechIntent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3);

        googleSpeechRecognizer.setRecognitionListener(new android.speech.RecognitionListener() {
            @Override
            public void onReadyForSpeech(android.os.Bundle params) {
                Log.d(TAG, "Google ready for speech");
                isListeningGoogle = true;
            }

            @Override
            public void onBeginningOfSpeech() {
                Log.d(TAG, "Google speech detected");
            }

            @Override public void onRmsChanged(float rmsdB) {}
            @Override public void onBufferReceived(byte[] buffer) {}

            @Override
            public void onEndOfSpeech() {
                Log.d(TAG, "Google speech ended");
                isListeningGoogle = false;
            }

            @Override
            public void onError(int error) {
                isListeningGoogle = false;
                String errorMsg = getErrorText(error);
                Log.e(TAG, "Google speech error: " + errorMsg);

                if (error == SpeechRecognizer.ERROR_NO_MATCH ||
                    error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                    speak("I didn't catch that.");
                } else if (error == SpeechRecognizer.ERROR_NETWORK ||
                           error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT) {
                    speak("No internet connection. Please connect to use commands.");
                }

                waitingForCommand = false;
                restartHandler.postDelayed(
                    VoiceService.this::startVoskListening, 
                    300
                );
            }

            @Override
            public void onResults(android.os.Bundle results) {
                isListeningGoogle = false;

                ArrayList<String> matches = results.getStringArrayList(
                    SpeechRecognizer.RESULTS_RECOGNITION
                );

                if (matches != null && !matches.isEmpty()) {
                    String recognized = matches.get(0).toLowerCase();
                    Log.d(TAG, "✅ Google recognized: " + recognized);

                    currentSpeechLanguage = detectPhilippineLanguageFromText(recognized);
                    setPhilippineTtsLanguage(currentSpeechLanguage);

                    handleCommand(recognized);
                } else {
                    Log.d(TAG, "No matches from Google");
                    waitingForCommand = false;
                    restartHandler.postDelayed(
                        VoiceService.this::startVoskListening,
                        100
                    );
                }
            }

            @Override
            public void onPartialResults(android.os.Bundle partialResults) {
                ArrayList<String> partial = partialResults.getStringArrayList(
                    SpeechRecognizer.RESULTS_RECOGNITION
                );
                if (partial != null && !partial.isEmpty()) {
                    Log.d(TAG, "Google partial: " + partial.get(0));
                }
            }

            @Override public void onEvent(int eventType, android.os.Bundle params) {}
        });
    }

    private void startGoogleListening() {
        if (googleSpeechRecognizer == null) {
            initGoogleSpeechRecognizer();
        }

        if (googleSpeechRecognizer == null) {
            Log.e(TAG, "Google SpeechRecognizer is null!");
            waitingForCommand = false;
            startVoskListening();
            return;
        }

        if (isListeningGoogle) {
            Log.d(TAG, "Google already listening");
            return;
        }

        try {
            googleSpeechRecognizer.cancel();
            Log.d(TAG, "Starting Google listening for command...");
            googleSpeechRecognizer.startListening(googleSpeechIntent);
        } catch (Exception e) {
            Log.e(TAG, "Error starting Google listening", e);
            isListeningGoogle = false;
            waitingForCommand = false;
            restartHandler.postDelayed(
                this::startVoskListening,
                500
            );
        }
    }

    // =======================
    // COMMAND HANDLING
    // =======================
    private void handleCommand(String text) {
        Log.d(TAG, "Processing command: " + text);
        waitingForCommand = false;

        new Thread(() -> {
            String response = CommandProcessor.processCommand(
                VoiceService.this,
                text,
                currentSpeechLanguage
            );

            mainHandler.post(() -> {
                if ("__OPEN_CAMERA__".equals(response)) {
                    speak("Wait, I'll take a look.");

                    mainHandler.postDelayed(() -> {
                        Intent i = new Intent(
                            VoiceService.this,
                            CameraLaunchActivity.class
                        );
                        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
                        i.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
                        startActivity(i);
                    }, 500);

                } else if (response != null && !response.trim().isEmpty()) {
                    speakWithRestart(response);
                } else {
                    restartHandler.postDelayed(
                        VoiceService.this::startVoskListening,
                        100
                    );
                }
            });
        }).start();
    }

    // =======================
    // 🇵🇭 LANGUAGE DETECTION
    // =======================
    private String detectPhilippineLanguageFromText(String text) {
        if (text == null) return "en-PH";

        if (text.matches(".*\\b(gid|wala|mayu|diin|sin-o|subong|namit)\\b.*")) {
            return "hil-PH";
        }

        if (text.matches(".*\\b(unsa|asa|kaayo|ayo|lagi|wala)\\b.*")) {
            return "ceb-PH";
        }

        if (text.matches(".*\\b(ano|saan|ngayon|kamusta|wala|dito)\\b.*")) {
            return "fil-PH";
        }

        return "en-PH";
    }

    private void setPhilippineTtsLanguage(String langCode) {
        if (tts == null) return;

        Locale targetLocale = Locale.forLanguageTag(langCode);
        int result = tts.setLanguage(targetLocale);

        // Log the result for debugging
        Log.d(TAG, "Attempting to set TTS language: " + langCode + " - Result: " + getTtsResultText(result));

        if (result == TextToSpeech.LANG_MISSING_DATA ||
            result == TextToSpeech.LANG_NOT_SUPPORTED) {
            
            // Try fallback languages based on the requested language
            if (langCode.startsWith("fil") || langCode.startsWith("tl")) {
                // Filipino/Tagalog - try fil-PH, then tl-PH, then en-PH
                if (trySetLanguage("fil-PH") || trySetLanguage("tl-PH") || trySetLanguage("en-PH")) {
                    return;
                }
            } else if (langCode.startsWith("ceb")) {
                // Cebuano - try ceb-PH, then fil-PH, then en-PH
                if (trySetLanguage("ceb-PH") || trySetLanguage("fil-PH") || trySetLanguage("en-PH")) {
                    return;
                }
            } else if (langCode.startsWith("hil")) {
                // Hiligaynon - try hil-PH, then fil-PH, then en-PH
                if (trySetLanguage("hil-PH") || trySetLanguage("fil-PH") || trySetLanguage("en-PH")) {
                    return;
                }
            }
            
            // Final fallback to English Philippines
            tts.setLanguage(Locale.forLanguageTag("en-PH"));
            Log.d(TAG, "Using fallback: en-PH");
        }
    }
    
    private boolean trySetLanguage(String langCode) {
        if (tts == null) return false;
        
        Locale locale = Locale.forLanguageTag(langCode);
        int result = tts.setLanguage(locale);
        
        if (result != TextToSpeech.LANG_MISSING_DATA && 
            result != TextToSpeech.LANG_NOT_SUPPORTED) {
            Log.d(TAG, "Successfully set TTS language: " + langCode);
            return true;
        }
        
        return false;
    }
    
    private String getTtsResultText(int result) {
        switch (result) {
            case TextToSpeech.LANG_AVAILABLE:
                return "LANG_AVAILABLE";
            case TextToSpeech.LANG_COUNTRY_AVAILABLE:
                return "LANG_COUNTRY_AVAILABLE";
            case TextToSpeech.LANG_COUNTRY_VAR_AVAILABLE:
                return "LANG_COUNTRY_VAR_AVAILABLE";
            case TextToSpeech.LANG_MISSING_DATA:
                return "LANG_MISSING_DATA";
            case TextToSpeech.LANG_NOT_SUPPORTED:
                return "LANG_NOT_SUPPORTED";
            default:
                return "UNKNOWN: " + result;
        }
    }

    private String getErrorText(int errorCode) {
        switch (errorCode) {
            case SpeechRecognizer.ERROR_AUDIO:
                return "ERROR_AUDIO";
            case SpeechRecognizer.ERROR_CLIENT:
                return "ERROR_CLIENT";
            case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS:
                return "ERROR_INSUFFICIENT_PERMISSIONS";
            case SpeechRecognizer.ERROR_NETWORK:
                return "ERROR_NETWORK";
            case SpeechRecognizer.ERROR_NETWORK_TIMEOUT:
                return "ERROR_NETWORK_TIMEOUT";
            case SpeechRecognizer.ERROR_NO_MATCH:
                return "ERROR_NO_MATCH";
            case SpeechRecognizer.ERROR_RECOGNIZER_BUSY:
                return "ERROR_RECOGNIZER_BUSY";
            case SpeechRecognizer.ERROR_SERVER:
                return "ERROR_SERVER";
            case SpeechRecognizer.ERROR_SPEECH_TIMEOUT:
                return "ERROR_SPEECH_TIMEOUT";
            default:
                return "Unknown error: " + errorCode;
        }
    }

    // =======================
    // NOTIFICATION
    // =======================
    private void createNotification() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                "Voya Assistant",
                NotificationManager.IMPORTANCE_LOW
            );

            channel.setSound(null, null);
            channel.setDescription("Always-on voice assistant");
            getSystemService(NotificationManager.class)
                .createNotificationChannel(channel);
        }

        NotificationCompat.Builder builder =
            new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("Voya Assistant")
                .setContentText("Active – Say \"Voya\" (works offline)")
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setSound(null);

        startForeground(1, builder.build());
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        
        stopVoskListening();
        
        if (googleSpeechRecognizer != null) {
            googleSpeechRecognizer.destroy();
            googleSpeechRecognizer = null;
        }
        
        if (voskModel != null) {
            voskModel.close();
            voskModel = null;
        }
        
        if (tts != null) {
            tts.shutdown();
            tts = null;
        }
        
        if (restartHandler != null) {
            restartHandler.removeCallbacksAndMessages(null);
        }
        
        if (mainHandler != null) {
            mainHandler.removeCallbacksAndMessages(null);
        }
    }
}
