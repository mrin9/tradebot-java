package org.tradebot.utils;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

/**
 * Centralized utility for session management and ID generation.
 * Ensures cross-platform consistency for session identification.
 */
public final class SessionUtils {

    private SessionUtils() {
        // Utility class
    }

    /**
     * Generates a standardized session ID for Java.
     * Format: MMMdd-HHmm-strategy-symbol-java
     */
    public static String generateSessionId(String strategyId, String symbol) {
        String strategyPart = strategyId != null ? strategyId.split("-")[0] : "unknown";
        if (strategyPart.length() > 10) {
            strategyPart = strategyPart.substring(0, 10);
        }

        String timePart = LocalDateTime.now().format(DateTimeFormatter.ofPattern("HHmm"));
        String datePart = LocalDateTime.now().format(DateTimeFormatter.ofPattern("MMMdd")).toLowerCase();
        String randomPart = UUID.randomUUID().toString().substring(0, 3);
        
        // If the symbol is "backtest", don't include it in the sessionId (it's redundant)
        if ("backtest".equalsIgnoreCase(symbol)) {
            return String.format("%s-%s-%s-%s-java", datePart, timePart, strategyPart, randomPart);
        }
        
        String cleanSymbol = symbol != null ? symbol.toLowerCase() : "nifty";
        return String.format("%s-%s-%s-%s-%s-java", datePart, timePart, strategyPart, cleanSymbol, randomPart);
    }
}
