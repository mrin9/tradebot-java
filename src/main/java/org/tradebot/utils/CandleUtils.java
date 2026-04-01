package org.tradebot.utils;

import java.util.ArrayList;
import java.util.List;
import org.bson.Document;

public class CandleUtils {

    /**
     * Aggregates a list of 1-minute candles into a list of larger interval candles.
     * 
     * @param input List of 1-minute candle Documents (with keys: t, o, h, l, c, v)
     * @param intervalSeconds Interval in seconds (must be a multiple of 60)
     * @return List of aggregated candle Documents
     */
    public static List<Document> aggregate(List<Document> input, int intervalSeconds) {
        if (intervalSeconds <= 60 || input.isEmpty()) {
            return input;
        }

        List<Document> result = new ArrayList<>();
        Document current = null;
        long periodStart = 0;

        for (Document doc : input) {
            long t = getLong(doc, "t");
            
            // Calculate the start of the current period
            long docPeriodStart = (t / intervalSeconds) * intervalSeconds;

            if (current == null || docPeriodStart != periodStart) {
                if (current != null) {
                    result.add(current);
                }
                periodStart = docPeriodStart;
                current = new Document()
                        .append("t", periodStart)
                        .append("o", getDouble(doc, "o"))
                        .append("h", getDouble(doc, "h"))
                        .append("l", getDouble(doc, "l"))
                        .append("c", getDouble(doc, "c"))
                        .append("v", getLong(doc, "v"))
                        .append("i", doc.get("i"));
            } else {
                current.put("h", Math.max(current.getDouble("h"), getDouble(doc, "h")));
                current.put("l", Math.min(current.getDouble("l"), getDouble(doc, "l")));
                current.put("c", getDouble(doc, "c"));
                current.put("v", getLong(current, "v") + getLong(doc, "v"));
            }
        }

        if (current != null) {
            result.add(current);
        }

        return result;
    }

    private static long getLong(Document doc, String key) {
        Object val = doc.get(key);
        if (val instanceof Number) {
            return ((Number) val).longValue();
        }
        return 0L;
    }

    private static double getDouble(Document doc, String key) {
        Object val = doc.get(key);
        if (val instanceof Number) {
            return ((Number) val).doubleValue();
        }
        return 0.0;
    }
}
