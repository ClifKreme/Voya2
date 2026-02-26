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

            // ---------- EXPANDED OFFLINE COMMANDS WITH FUZZY MATCHING ----------

            // Time - more flexible matching (check early)
            if (matchesFuzzy(lowerCommand, 
                "time", "oras", "takna", "what time", "tell time", "whats time", "what's time")) {
                String time = new SimpleDateFormat("h:mm a", Locale.getDefault()).format(new Date());
                String response = localize("The time is ", languageCode) + time;
                memory.addTurn(command, response);
                return response;
            }

            // Date - more flexible matching (check early, before "thank you")
            if (lowerCommand.matches(".*(the\\s*the|they\\s*they|they\\s*the).*") ||
                matchesFuzzy(lowerCommand, 
                "date", "petsa", "what date", "whats date", "today date", "todays date") ||
                (lowerCommand.contains("that") && lowerCommand.contains("the") && 
                 !lowerCommand.contains("thank") && !lowerCommand.contains("what is that"))) {
                String date = new SimpleDateFormat("EEEE, MMMM d, yyyy", Locale.getDefault()).format(new Date());
                String response = localize("Today is ", languageCode) + date;
                memory.addTurn(command, response);
                return response;
            }

            // Day of week - more flexible
            if (matchesFuzzy(lowerCommand, 
                "what day", "which day", "day today", "day is it", "araw", "adlaw ngayon")) {
                String day = new SimpleDateFormat("EEEE", Locale.getDefault()).format(new Date());
                String response = localize("Today is ", languageCode) + day;
                memory.addTurn(command, response);
                return response;
            }

            // Camera/Vision commands - more specific matching
            if (matchesCamera(lowerCommand)) {
                return "__OPEN_CAMERA__";
            }

            // Greetings - more flexible
            if (matchesFuzzy(lowerCommand, 
                "hello", "hi", "hey", "kumusta", "kamusta", "helo", "halo")) {
                String response = getRandomGreeting(languageCode);
                memory.addTurn(command, response);
                return response;
            }

            // How are you - more flexible
            if (matchesFuzzy(lowerCommand, 
                "how are you", "how you", "kamusta ka", "kumusta ka", "how r you")) {
                String response = localize("I'm doing well, thank you for asking!", languageCode);
                memory.addTurn(command, response);
                return response;
            }

            // Thank you - more specific to avoid false matches
            if (lowerCommand.matches(".*(thank\\s*you|thanks|salamat).*") ||
                (lowerCommand.contains("thank") && !lowerCommand.contains("that"))) {
                String response = localize("You're welcome!", languageCode);
                memory.addTurn(command, response);
                return response;
            }

            // Name - more flexible
            if (matchesFuzzy(lowerCommand, 
                "your name", "who are you", "who you", "sino ka", "sin-o ka", 
                "whats your name", "what's your name")) {
                String response = localize("I am Voya, your Philippine voice assistant.", languageCode);
                memory.addTurn(command, response);
                return response;
            }

            // Help - more flexible
            if (matchesFuzzy(lowerCommand, 
                "help", "tulong", "tabang", "help me", "assist", "what can you do")) {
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

            // Battery (placeholder) - more flexible
            if (matchesFuzzy(lowerCommand, 
                "battery", "baterya", "battery level", "battery status")) {
                String response = localize("I cannot check battery status yet.", languageCode);
                memory.addTurn(command, response);
                return response;
            }

            // Weather (requires internet) - more flexible
            if (matchesFuzzy(lowerCommand, 
                "weather", "panahon", "tiempo", "whats weather", "what's weather", 
                "weather like", "weather today")) {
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
            } else if ("ai_followup".equals(optionContext)) {
                // User selected a follow-up option from AI
                // Treat it as a new question to the AI
                ConversationMemory memory = ConversationMemory.getInstance();
                
                if (isNetworkAvailable(context)) {
                    return callDeepSeekAPI(selection, lang, memory);
                } else {
                    return localize("I need internet to answer that.", lang);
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

                // System message with follow-up instruction
                messagesJson.append("{\"role\": \"system\", \"content\": \"")
                        .append("You are Voya, a Philippine voice assistant. ")
                        .append("The user is speaking in ").append(languageName).append(". ")
                        .append("Respond ONLY in ").append(languageName).append(". ")
                        .append("Do NOT translate. Do NOT switch languages. ")
                        .append("Use natural everyday words native speakers use. ")
                        .append("Keep answers short (1–2 sentences). ")
                        .append("After answering, if the topic is complex or has related subtopics, ")
                        .append("suggest 2-3 follow-up options by saying: ")
                        .append("'If you want, I can also explain: [option 1], [option 2], or [option 3].' ")
                        .append("Make options specific and relevant to what you just explained. ")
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
                        + "\"max_tokens\": 250,"  // Increased for follow-up options
                        + "\"temperature\": 0.7"  // Slightly higher for more creative suggestions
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
                    String answer = parseAnswer(body);
                    
                    // Extract and set follow-up options if present
                    extractAndSetOptions(answer, memory);
                    
                    return answer;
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
        // EXTRACT FOLLOW-UP OPTIONS
        // =======================
        private static void extractAndSetOptions(String response, ConversationMemory memory) {
            // Look for follow-up options pattern
            // Pattern: "If you want, I can also explain: [option1], [option2], or [option3]"
            
            if (response == null || !response.toLowerCase().contains("if you want")) {
                return;
            }
            
            try {
                // Find the options part
                String lowerResponse = response.toLowerCase();
                int startIdx = lowerResponse.indexOf("if you want");
                
                if (startIdx == -1) return;
                
                String optionsPart = response.substring(startIdx);
                
                // Extract options between colons and periods
                int colonIdx = optionsPart.indexOf(":");
                if (colonIdx == -1) return;
                
                String optionsText = optionsPart.substring(colonIdx + 1).trim();
                
                // Remove trailing period or question mark
                optionsText = optionsText.replaceAll("[.?!]$", "").trim();
                
                // Split by common delimiters
                String[] rawOptions = optionsText.split(",\\s*or\\s*|,\\s*|\\s+or\\s+");
                
                List<String> cleanOptions = new ArrayList<>();
                for (String option : rawOptions) {
                    String cleaned = option.trim();
                    if (!cleaned.isEmpty() && cleaned.length() > 3) {
                        // Capitalize first letter
                        cleaned = cleaned.substring(0, 1).toUpperCase() + cleaned.substring(1);
                        cleanOptions.add(cleaned);
                    }
                }
                
                if (cleanOptions.size() >= 2) {
                    memory.setOptions("ai_followup", cleanOptions);
                    Log.d(TAG, "Set " + cleanOptions.size() + " follow-up options");
                }
                
            } catch (Exception e) {
                Log.e(TAG, "Error extracting options", e);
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
        
        // =======================
        // FUZZY COMMAND MATCHING
        // =======================
        private static boolean matchesFuzzy(String input, String... keywords) {
            if (input == null || input.isEmpty()) return false;
            
            input = input.toLowerCase().trim();
            
            // Remove spaces for compound word matching (e.g., "or us" -> "orus" matches "oras")
            String inputNoSpaces = input.replace(" ", "");
            
            // Check if any keyword is contained in the input
            for (String keyword : keywords) {
                String keywordLower = keyword.toLowerCase();
                
                // Direct match
                if (input.contains(keywordLower)) {
                    return true;
                }
                
                // Match without spaces (handles "or us" -> "orus" matching "oras")
                if (inputNoSpaces.contains(keywordLower.replace(" ", ""))) {
                    return true;
                }
                
                // Fuzzy match on no-space version
                if (fuzzyWordMatch(inputNoSpaces, keywordLower.replace(" ", ""))) {
                    return true;
                }
            }
            
            // Check for fuzzy matches (allowing for small typos)
            String[] inputWords = input.split("\\s+");
            for (String keyword : keywords) {
                String[] keywordWords = keyword.toLowerCase().split("\\s+");
                
                // For multi-word keywords, check if most words match
                if (keywordWords.length > 1) {
                    int matchCount = 0;
                    for (String keyWord : keywordWords) {
                        for (String inputWord : inputWords) {
                            if (fuzzyWordMatch(inputWord, keyWord)) {
                                matchCount++;
                                break;
                            }
                        }
                    }
                    // If at least 70% of keyword words match
                    if (matchCount >= keywordWords.length * 0.7) {
                        return true;
                    }
                } else {
                    // Single word keyword - check each input word
                    for (String inputWord : inputWords) {
                        if (fuzzyWordMatch(inputWord, keyword.toLowerCase())) {
                            return true;
                        }
                    }
                }
            }
            
            // Special phonetic matches for Filipino words
            if (matchesPhonetic(input, keywords)) {
                return true;
            }
            
            return false;
        }
        
        private static boolean matchesPhonetic(String input, String... keywords) {
            // Handle common Filipino word misrecognitions
            String normalized = input.replace(" ", "").toLowerCase();
            
            for (String keyword : keywords) {
                String keywordNorm = keyword.replace(" ", "").toLowerCase();
                
                // Phonetic variations
                if (keywordNorm.equals("oras")) {
                    if (normalized.contains("orus") || 
                        normalized.contains("oras") || 
                        normalized.contains("horas") ||
                        normalized.matches(".*o\\s*r\\s*[au]s.*")) {
                        return true;
                    }
                }
                
                if (keywordNorm.equals("date")) {
                    if (normalized.contains("date") || 
                        normalized.contains("thethe") ||
                        normalized.contains("theythe") ||
                        normalized.contains("theythey") ||
                        normalized.contains("deit") ||
                        normalized.contains("dayt")) {
                        return true;
                    }
                }
                
                if (keywordNorm.equals("petsa")) {
                    if (normalized.contains("petsa") || 
                        normalized.contains("pecha") ||
                        normalized.contains("petcha")) {
                        return true;
                    }
                }
                
                if (keywordNorm.equals("adlaw")) {
                    if (normalized.contains("adlaw") || 
                        normalized.contains("adlao") ||
                        normalized.contains("adlau")) {
                        return true;
                    }
                }
                
                if (keywordNorm.equals("kumusta") || keywordNorm.equals("kamusta")) {
                    if (normalized.contains("kumusta") || 
                        normalized.contains("kamusta") ||
                        normalized.contains("komusta") ||
                        normalized.contains("kamosta")) {
                        return true;
                    }
                }
                
                if (keywordNorm.equals("salamat")) {
                    if (normalized.contains("salamat") || 
                        normalized.contains("salamat") ||
                        normalized.contains("salamat")) {
                        return true;
                    }
                }
            }
            
            return false;
        }
        
        // =======================
        // CAMERA COMMAND MATCHING (MORE SPECIFIC)
        // =======================
        private static boolean matchesCamera(String input) {
            if (input == null || input.isEmpty()) return false;
            
            input = input.toLowerCase().trim();
            
            // Specific camera phrases that require context
            String[] cameraPatterns = {
                "front of me",
                "in front of me", 
                "what's in front",
                "whats in front",
                "what in front",
                "show me what",
                "show me whats",
                "what's there",
                "whats there",
                "what there",
                "look at",
                "see what",
                "describe what",
                "open camera",
                "use camera",
                "take picture",
                "tan-aw",      // Cebuano/Hiligaynon
                "tingnan",     // Tagalog
                "makita"       // Filipino
            };
            
            // Check for specific camera patterns
            for (String pattern : cameraPatterns) {
                if (input.contains(pattern)) {
                    return true;
                }
            }
            
            // Single word triggers only if they're the main word (not part of other questions)
            String[] singleWordTriggers = {"camera", "look", "see", "describe", "show"};
            
            for (String trigger : singleWordTriggers) {
                // Must be standalone or at start/end of sentence
                if (input.equals(trigger) || 
                    input.startsWith(trigger + " ") || 
                    input.endsWith(" " + trigger) ||
                    input.matches(".*\\b" + trigger + "\\b.*")) {
                    
                    // But exclude if it's part of a question about something else
                    if (input.contains("what is") || 
                        input.contains("what's") ||
                        input.contains("whats") && !input.contains("front") && !input.contains("there")) {
                        continue; // Skip this trigger
                    }
                    
                    return true;
                }
            }
            
            return false;
        }
        
        private static boolean fuzzyWordMatch(String word1, String word2) {
            // Exact match
            if (word1.equals(word2)) return true;
            
            // Length difference too large
            if (Math.abs(word1.length() - word2.length()) > 2) return false;
            
            // Calculate similarity
            int distance = levenshteinDistance(word1, word2);
            int maxLen = Math.max(word1.length(), word2.length());
            
            // Allow 1-2 character differences depending on word length
            if (maxLen <= 4) {
                return distance <= 1; // Short words: 1 char difference
            } else {
                return distance <= 2; // Longer words: 2 char difference
            }
        }
        
        private static int levenshteinDistance(String s1, String s2) {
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
    }