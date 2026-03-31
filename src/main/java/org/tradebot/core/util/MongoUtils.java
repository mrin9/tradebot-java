package org.tradebot.core.util;

import org.bson.Document;

public final class MongoUtils {

  private MongoUtils() {
  }

  public static double getDouble(Document doc, String key) {
    Object val = doc.get(key);
    if (val == null) {
      return 0.0;
    }
    if (val instanceof Number) {
      return ((Number) val).doubleValue();
    }
    try {
      return Double.parseDouble(val.toString());
    } catch (Exception e) {
      return 0.0;
    }
  }

  public static long getLong(Document doc, String key) {
    Object val = doc.get(key);
    if (val == null) {
      return 0L;
    }
    if (val instanceof Number) {
      return ((Number) val).longValue();
    }
    try {
      return Long.parseLong(val.toString());
    } catch (Exception e) {
      return 0L;
    }
  }

  public static int getInt(Document doc, String key) {
    Object val = doc.get(key);
    if (val == null) {
      return 0;
    }
    if (val instanceof Number) {
      return ((Number) val).intValue();
    }
    try {
      return Integer.parseInt(val.toString());
    } catch (Exception e) {
      return 0;
    }
  }

  public static String getString(Document doc, String key) {
    Object val = doc.get(key);
    return val == null ? null : val.toString();
  }
}
