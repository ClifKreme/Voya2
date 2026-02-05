package com.example.voya2;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Random;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

public class CommandProcessor {

    private static final String TAG = "CommandProcessor";

    private static final String DEEPSEEK_API_KEY = "sk-ad6dc803dba94a80b396419180d585e7";
    private static final String DEEPSEEK_ENDPOINT =
            "https://api.deepseek.com/v1/chat/completions";

    // =======================
    // MAIN ENTRY
    // =======================
    public static String processCommand(
            Context context,
            String command,
            String languageCode
    ) {
        Log.d(TAG, "Processing command: " + command);
        Log.d(TAG, "Detected languageCode: " + languageCode);

        String lowerCommand = command.toLowerCase().trim();

        ConversationMemory memory = ConversationMemory.getInstance();

        // ---------- MEMORY COMMANDS ----------

        // Repeat last response
        if (lowerCommand.matches(".*(repeat|ulit|balik|paminawa|uliton).*")) {
            String lastResponse = memory.getLastResponse();
            if (lastResponse != null && !lastResponse.isEmpty()) {
                return lastResponse;
            } else {
                return localize("I don't have anything to repeat yet.", languageCode);
            }
        }

        // Clear conversation
        if (lowerCommand.matches(".*(forget|clear|kalimot|limuton|kalimutan).*")) {
            memory.clearMemory();
            return localize("Okay, I've cleared our conversation.", languageCode);
        }

        // What did I say / ask
        if (lowerCommand.matches(".*(what did i say|what did i ask|ano ang ginhambal ko|unsa akong gisulti).*")) {
            String lastInput = memory.getLastUserInput();
            if (lastInput != null && !lastInput.isEmpty()) {
                return localize("You said: ", languageCode) + lastInput;
            } else {
                return localize("I don't remember what you said.", languageCode);
            }
        }

        // ---------- OPTION SELECTION ----------

        ConversationMemory.OptionState options = memory.getCurrentOptions();
        if (options != null && !options.isExpired()) {
            // Check if user is selecting an option
            String selectedOption = matchOption(lowerCommand, options.options, languageCode);
            if (selectedOption != null) {
                memory.clearOptions();

                // Process the selected option
                String response = processOptionSelection(
                        context,
                        selectedOption,
                        options.context,
                        languageCode
                );

                memory.addTurn(command, response);
                return response;
            }
        }

        // ---------- EXPANDED OFFLINE COMMANDS ----------

        // Time
        if (lowerCommand.matches(".*(time|oras|takna).*")) {
            String time = new SimpleDateFormat("h:mm a", Locale.getDefault()).format(new Date());
            String response = localize("The time is ", languageCode) + time;
            memory.addTurn(command, response);
            return response;
        }

        // Date
        if (lowerCommand.matches(".*(date|petsa|adlaw).*")) {
            String date = new SimpleDateFormat("EEEE, MMMM d, yyyy", Locale.getDefault()).format(new Date());
            String response = localize("Today is ", languageCode) + date;
            memory.addTurn(command, response);
            return response;
        }

        // Day of week
        if (lowerCommand.matches(".*(day|adlaw|araw).*")) {
            String day = new SimpleDateFormat("EEEE", Locale.getDefault()).format(new Date());
            String response = localize("Today is ", languageCode) + day;
            memory.addTurn(command, response);
            return response;
        }

        // Camera/Vision commands
        if (lowerCommand.matches(".*(front of me|see|look|tan-aw|tingnan|makita).*")) {
            return "__OPEN_CAMERA__";
        }

        // Greetings
        if (lowerCommand.matches(".*(hello|hi|hey|kumusta|kamusta).*")) {
            String response = getRandomGreeting(languageCode);
            memory.addTurn(command, response);
            return response;
        }

        // How are you
        if (lowerCommand.matches(".*(how are you|kamusta ka|kumusta ka).*")) {
            String response = localize("I'm doing well, thank you for asking!", languageCode);
            memory.addTurn(command, response);
            return response;
        }

        // Thank you
        if (lowerCommand.matches(".*(thank you|thanks|salamat).*")) {
            String response = localize("You're welcome!", languageCode);
            memory.addTurn(command, response);
            return response;
        }

        // Name
        if (lowerCommand.matches(".*(your name|who are you|sino ka|sin-o ka).*")) {
            String response = localize("I am Voya, your Philippine voice assistant.", languageCode);
            memory.addTurn(command, response);
            return response;
        }

        // Help - WITH OPTIONS EXAMPLE
        if (lowerCommand.matches(".*(help|tulong|tabang).*")) {
            String helpText = localize(
                    "I can help with: time and date, describe what's in front of you, " +
                            "answer questions, or have a conversation. What would you like?",
                    languageCode
            );

            // Set options for user to choose
            List<String> helpOptions = Arrays.asList(
                    "Tell me the time",
                    "What's the date",
                    "Look at something",
                    "Just chat"
            );

            memory.setOptions("help_menu", helpOptions);
            memory.addTurn(command, helpText);

            return helpText;
        }

        // Battery (placeholder)
        if (lowerCommand.matches(".*(battery|baterya).*")) {
            String response = localize("I cannot check battery status yet.", languageCode);
            memory.addTurn(command, response);
            return response;
        }

        // Weather (requires internet)
        if (lowerCommand.matches(".*(weather|panahon|tiempo).*")) {
            if (!isNetworkAvailable(context)) {
                String response = localize("I need internet to check the weather.", languageCode);
                memory.addTurn(command, response);
                return response;
            }
        }

        // ---------- CHECK INTERNET FOR AI ----------
        if (!isNetworkAvailable(context)) {
            String response = localize(
                    "I'm offline right now. I can still tell you the time, date, " +
                            "or describe what's in front of you.",
                    languageCode
            );
            memory.addTurn(command, response);
            return response;
        }

        // ---------- ONLINE (DEEPSEEK) WITH MEMORY ----------
        String response = callDeepSeekAPI(lowerCommand, languageCode, memory);
        memory.addTurn(command, response);
        return response;
    }

    // =======================
    // OPTION MATCHING
    // =======================

    private static String matchOption(String input, List<String> options, String lang) {
        // Try exact match first
        for (String option : options) {
            if (input.equalsIgnoreCase(option.toLowerCase())) {
                return option;
            }
        }

        // Try number selection (first, second, third, etc.)
        if (input.matches(".*(first|una|primero).*") && options.size() >= 1) {
            return options.get(0);
        }
        if (input.matches(".*(second|ikaduha|pangalawa).*") && options.size() >= 2) {
            return options.get(1);
        }
        if (input.matches(".*(third|ikatulo|pangatlo).*") && options.size() >= 3) {
            return options.get(2);
        }
        if (input.matches(".*(fourth|ikaapat).*") && options.size() >= 4) {
            return options.get(3);
        }

        // Try partial match
        for (String option : options) {
            String[] optionWords = option.toLowerCase().split("\\s+");
            for (String word : optionWords) {
                if (word.length() > 3 && input.contains(word)) {
                    return option;
                }
            }
        }

        return null;
    }

    private static String processOptionSelection(
            Context context,
            String selection,
            String optionContext,
            String lang
    ) {
        // Handle different option contexts
        if ("help_menu".equals(optionContext)) {
            if (selection.contains("time")) {
                String time = new SimpleDateFormat("h:mm a", Locale.getDefault()).format(new Date());
                return localize("The time is ", lang) + time;
            } else if (selection.contains("date")) {
                String date = new SimpleDateFormat("EEEE, MMMM d, yyyy", Locale.getDefault()).format(new Date());
                return localize("Today is ", lang) + date;
            } else if (selection.contains("Look") || selection.contains("something")) {
                return "__OPEN_CAMERA__";
            } else if (selection.contains("chat")) {
                return localize("Great! What would you like to talk about?", lang);
            }
        }

        // Default response
        return localize("Okay, you selected: ", lang) + selection;
    }

    // =======================
    // NETWORK CHECK
    // =======================
    private static boolean isNetworkAvailable(Context context) {
        try {
            ConnectivityManager cm =
                    (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);

            if (cm == null) return false;

            NetworkInfo activeNetwork = cm.getActiveNetworkInfo();
            return activeNetwork != null && activeNetwork.isConnectedOrConnecting();

        } catch (Exception e) {
            Log.e(TAG, "Error checking network", e);
            return false;
        }
    }

    // =======================
    // DEEPSEEK CALL WITH MEMORY
    // =======================
    private static String callDeepSeekAPI(
            String question,
            String languageCode,
            ConversationMemory memory
    ) {
        Log.d(TAG, "Calling DeepSeek API with conversation context");

        try {
            OkHttpClient client = new OkHttpClient.Builder()
                    .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
                    .readTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
                    .build();

            MediaType JSON = MediaType.get("application/json; charset=utf-8");

            String languageName = languageNameFromCode(languageCode);

            // Build messages array with conversation history
            StringBuilder messagesJson = new StringBuilder();
            messagesJson.append("[");

            // System message
            messagesJson.append("{\"role\": \"system\", \"content\": \"")
                    .append("You are Voya, a Philippine voice assistant. ")
                    .append("The user is speaking in ").append(languageName).append(". ")
                    .append("Respond ONLY in ").append(languageName).append(". ")
                    .append("Do NOT translate. Do NOT switch languages. ")
                    .append("Use natural everyday words native speakers use. ")
                    .append("Keep answers short (1–2 sentences). ")
                    .append("Plain text only.\"},");

            // Add recent conversation history for context
            List<ConversationMemory.ConversationTurn> history = memory.getConversationHistory();
            int startIndex = Math.max(0, history.size() - 3); // Last 3 turns

            for (int i = startIndex; i < history.size(); i++) {
                ConversationMemory.ConversationTurn turn = history.get(i);
                messagesJson.append("{\"role\": \"user\", \"content\": \"")
                        .append(escapeJson(turn.userInput))
                        .append("\"},");
                messagesJson.append("{\"role\": \"assistant\", \"content\": \"")
                        .append(escapeJson(turn.assistantResponse))
                        .append("\"},");
            }

            // Current question
            messagesJson.append("{\"role\": \"user\", \"content\": \"")
                    .append(escapeJson(question))
                    .append("\"}");

            messagesJson.append("]");

            String jsonBody = "{"
                    + "\"model\": \"deepseek-chat\","
                    + "\"messages\": " + messagesJson.toString() + ","
                    + "\"max_tokens\": 180,"
                    + "\"temperature\": 0.6"
                    + "}";

            Request request = new Request.Builder()
                    .url(DEEPSEEK_ENDPOINT)
                    .addHeader("Authorization", "Bearer " + DEEPSEEK_API_KEY)
                    .addHeader("Content-Type", "application/json")
                    .post(RequestBody.create(jsonBody, JSON))
                    .build();

            Response response = client.newCall(request).execute();

            if (response.isSuccessful() && response.body() != null) {
                String body = response.body().string();
                response.close();
                return parseAnswer(body);
            } else {
                Log.e(TAG, "API error: " + response.code());
                response.close();
                return localize(
                        "Sorry, I can't reach the AI right now.",
                        languageCode
                );
            }

        } catch (java.net.SocketTimeoutException e) {
            Log.e(TAG, "API timeout", e);
            return localize("The connection timed out. Please try again.", languageCode);

        } catch (java.io.IOException e) {
            Log.e(TAG, "Network error calling API", e);
            return localize(
                    "I couldn't connect to the internet. Check your connection.",
                    languageCode
            );

        } catch (Exception e) {
            Log.e(TAG, "Exception calling API", e);
            return localize(
                    "Sorry, something went wrong.",
                    languageCode
            );
        }
    }

    // =======================
    // LANGUAGE HELPERS
    // =======================
    private static String languageNameFromCode(String code) {
        if (code == null) return "English (Philippines)";

        switch (code) {
            case "hil-PH":
                return "Hiligaynon (Ilonggo)";
            case "ceb-PH":
                return "Cebuano (Bisaya)";
            case "fil-PH":
                return "Filipino (Tagalog)";
            case "en-PH":
            default:
                return "English (Philippines)";
        }
    }

    private static String localize(String english, String lang) {
        if (lang == null) return english;

        switch (lang) {
            case "hil-PH":
                // Hiligaynon localizations
                if (english.startsWith("Hello"))
                    return "Kumusta! Ano ang mabulig ko sa imo?";
                if (english.startsWith("Today is "))
                    return "Subong nga adlaw amo ang ";
                if (english.startsWith("The time is "))
                    return "Ang oras subong amo ang ";
                if (english.contains("offline"))
                    return "Wala ko sang internet subong. Mabulig ko pa gid sa oras, petsa, ukon tan-awon ang atubangan mo.";
                if (english.contains("You're welcome"))
                    return "Wala sing anuman!";
                if (english.contains("I am Voya"))
                    return "Ako si Voya, ang imo Philippine voice assistant.";
                if (english.contains("I need internet"))
                    return "Kinahanglan ko sang internet para sa ina.";
                if (english.contains("don't have anything to repeat"))
                    return "Wala ko sang mapaminaw ulit.";
                if (english.contains("cleared our conversation"))
                    return "Okay, nakalimtan ko na ang aton hambal-hambal.";
                if (english.contains("You said"))
                    return "Ginhambal mo: ";
                if (english.contains("What would you like"))
                    return "Ano ang gusto mo?";
                break;

            case "ceb-PH":
                // Cebuano localizations
                if (english.startsWith("Hello"))
                    return "Kumusta! Unsa may akong matabang?";
                if (english.startsWith("Today is "))
                    return "Karon nga adlaw mao ang ";
                if (english.startsWith("The time is "))
                    return "Ang oras karon mao ang ";
                if (english.contains("offline"))
                    return "Wala koy internet karon. Makatabang gihapon ko sa oras, petsa, o tan-awon ang atubangan nimo.";
                if (english.contains("You're welcome"))
                    return "Walay sapayan!";
                if (english.contains("I am Voya"))
                    return "Ako si Voya, ang imong Philippine voice assistant.";
                if (english.contains("I need internet"))
                    return "Kinahanglan kog internet para ana.";
                if (english.contains("don't have anything to repeat"))
                    return "Wala koy ikabalik.";
                if (english.contains("cleared our conversation"))
                    return "Okay, nakalimot na ko sa atong panagsulti.";
                if (english.contains("You said"))
                    return "Imong gisulti: ";
                if (english.contains("What would you like"))
                    return "Unsa ang gusto nimo?";
                break;

            case "fil-PH":
                // Filipino/Tagalog localizations
                if (english.startsWith("Hello"))
                    return "Kamusta! Ano ang maitutulong ko?";
                if (english.startsWith("Today is "))
                    return "Ngayon ay ";
                if (english.startsWith("The time is "))
                    return "Ang oras ngayon ay ";
                if (english.contains("offline"))
                    return "Wala akong internet ngayon. Pero maaari ko pa ring sabihin ang oras, petsa, o tingnan ang nasa harap mo.";
                if (english.contains("You're welcome"))
                    return "Walang anuman!";
                if (english.contains("I am Voya"))
                    return "Ako si Voya, ang iyong Philippine voice assistant.";
                if (english.contains("I need internet"))
                    return "Kailangan ko ng internet para diyan.";
                if (english.contains("don't have anything to repeat"))
                    return "Wala pa akong maiuulit.";
                if (english.contains("cleared our conversation"))
                    return "Okay, nakalimutan ko na ang ating pag-uusap.";
                if (english.contains("You said"))
                    return "Sinabi mo: ";
                if (english.contains("What would you like"))
                    return "Ano ang gusto mo?";
                break;
        }
        return english;
    }

    private static String getRandomGreeting(String lang) {
        Random random = new Random();
        String[] greetings;

        switch (lang) {
            case "hil-PH":
                greetings = new String[]{
                        "Kumusta! Ano ang mabulig ko sa imo?",
                        "Maayong adlaw! Ano ang imo kinahanglan?",
                        "Kumusta! Nag-abot ka sa husto nga tion."
                };
                break;
            case "ceb-PH":
                greetings = new String[]{
                        "Kumusta! Unsa may akong matabang?",
                        "Maayong adlaw! Unsa ang imong kinahanglan?",
                        "Kumusta! Naa ko dinhi aron motabang."
                };
                break;
            case "fil-PH":
                greetings = new String[]{
                        "Kamusta! Ano ang maitutulong ko?",
                        "Magandang araw! Ano ang kailangan mo?",
                        "Kamusta! Nandito ako para tumulong."
                };
                break;
            default:
                greetings = new String[]{
                        "Hello! How can I help you today?",
                        "Hi there! What can I do for you?",
                        "Hey! I'm here to assist you."
                };
        }

        return greetings[random.nextInt(greetings.length)];
    }

    // =======================
    // RESPONSE PARSING
    // =======================
    private static String parseAnswer(String responseBody) {
        try {
            JSONObject json = new JSONObject(responseBody);
            JSONArray choices = json.getJSONArray("choices");
            JSONObject message = choices
                    .getJSONObject(0)
                    .getJSONObject("message");
            return cleanResponse(message.getString("content"));
        } catch (Exception e) {
            Log.e(TAG, "JSON parse error", e);
            return "I received a response but couldn't read it.";
        }
    }

    private static String cleanResponse(String text) {
        if (text == null) return "";

        String cleaned = text
                .replaceAll("[#*_`]", "")
                .replaceAll("\\s+", " ")
                .trim();

        if (!cleaned.matches(".*[.!?]$")) {
            cleaned += ".";
        }
        return cleaned;
    }
    
    private static String escapeJson(String text) {
        return text.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r")
                .replace("\t", "\\t");
    }
}