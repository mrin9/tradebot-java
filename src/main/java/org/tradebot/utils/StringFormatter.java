package org.tradebot.utils;

public final class StringFormatter {

  private StringFormatter() {
  }

  /**
   * Helper to format a string with padded length to align columns in logs
   */
  public static String padRight(String s, int n) {
    return String.format("%-" + n + "s", s);
  }

  /**
   * Helper to format a string with left padded length
   */
  public static String padLeft(String s, int n) {
    return String.format("%" + n + "s", s);
  }
}
