package com.example.voya2;

import android.os.Handler;
import android.util.Log;
import java.util.ArrayList;
import java.util.List;

public class ConversationMemory {

    private static final String TAG = "ConversationMemory";

    // Singleton instance
    private static ConversationMemory instance;

    // Memory settings
    private static final int MAX_HISTORY_SIZE = 10;
    private static final long MEMORY_TIMEOUT_MS = 120000; // 2 minutes

    // Conversation data
    private List<ConversationTurn> conversationHistory;
    private String lastResponse;
    private String lastUserInput;
    private OptionState currentOptions;

    // Timeout handler
    private Handler timeoutHandler;
    private Runnable clearMemoryRunnable;

    // Conversation turn model
    public static class ConversationTurn {
        public String userInput;
        public String assistantResponse;
        public long timestamp;

        public ConversationTurn(String userInput, String assistantResponse) {
            this.userInput = userInput;
            this.assistantResponse = assistantResponse;
            this.timestamp = System.currentTimeMillis();
        }
    }

    // Option state for multi-turn interactions
    public static class OptionState {
        public String context;
        public List<String> options;
        public long createdAt;

        public OptionState(String context, List<String> options) {
            this.context = context;
            this.options = options;
            this.createdAt = System.currentTimeMillis();
        }

        public boolean isExpired() {
            return System.currentTimeMillis() - createdAt > 60000; // 1 minute
        }
    }

    private ConversationMemory() {
        conversationHistory = new ArrayList<>();
        timeoutHandler = new Handler(android.os.Looper.getMainLooper());
        setupClearMemoryRunnable();
    }

    public static synchronized ConversationMemory getInstance() {
        if (instance == null) {
            instance = new ConversationMemory();
        }
        return instance;
    }

    // =======================
    // MEMORY MANAGEMENT
    // =======================

    public void addTurn(String userInput, String assistantResponse) {
        Log.d(TAG, "Adding turn to memory");

        this.lastUserInput = userInput;
        this.lastResponse = assistantResponse;

        ConversationTurn turn = new ConversationTurn(userInput, assistantResponse);
        conversationHistory.add(turn);

        // Keep only recent history
        if (conversationHistory.size() > MAX_HISTORY_SIZE) {
            conversationHistory.remove(0);
        }

        // Reset timeout
        resetMemoryTimeout();
    }

    public String getLastResponse() {
        return lastResponse;
    }

    public String getLastUserInput() {
        return lastUserInput;
    }

    public List<ConversationTurn> getConversationHistory() {
        return new ArrayList<>(conversationHistory);
    }

    public String getConversationContext() {
        if (conversationHistory.isEmpty()) {
            return "";
        }

        StringBuilder context = new StringBuilder();
        // Get last 3 turns for context
        int start = Math.max(0, conversationHistory.size() - 3);

        for (int i = start; i < conversationHistory.size(); i++) {
            ConversationTurn turn = conversationHistory.get(i);
            context.append("User: ").append(turn.userInput).append("\n");
            context.append("Assistant: ").append(turn.assistantResponse).append("\n");
        }

        return context.toString();
    }

    public void clearMemory() {
        Log.d(TAG, "Clearing conversation memory");
        conversationHistory.clear();
        lastResponse = null;
        lastUserInput = null;
        currentOptions = null;
        cancelMemoryTimeout();
    }

    // =======================
    // OPTION STATE MANAGEMENT
    // =======================

    public void setOptions(String context, List<String> options) {
        this.currentOptions = new OptionState(context, options);
        Log.d(TAG, "Options set: " + options.size() + " options available");
    }

    public OptionState getCurrentOptions() {
        if (currentOptions != null && currentOptions.isExpired()) {
            currentOptions = null;
        }
        return currentOptions;
    }

    public void clearOptions() {
        currentOptions = null;
    }

    public boolean hasActiveOptions() {
        return currentOptions != null && !currentOptions.isExpired();
    }

    // =======================
    // TIMEOUT MANAGEMENT
    // =======================

    private void setupClearMemoryRunnable() {
        clearMemoryRunnable = new Runnable() {
            @Override
            public void run() {
                Log.d(TAG, "Memory timeout - clearing conversation");
                clearMemory();
            }
        };
    }

    private void resetMemoryTimeout() {
        cancelMemoryTimeout();
        timeoutHandler.postDelayed(clearMemoryRunnable, MEMORY_TIMEOUT_MS);
    }

    private void cancelMemoryTimeout() {
        timeoutHandler.removeCallbacks(clearMemoryRunnable);
    }

    public void destroy() {
        cancelMemoryTimeout();
        clearMemory();
    }
}