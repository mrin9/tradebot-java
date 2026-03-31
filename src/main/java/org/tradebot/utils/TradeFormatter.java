package org.tradebot.utils;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.eclipse.microprofile.config.ConfigProvider;

public class TradeFormatter {

  // Emojis
  public static final String EMOJI_ENTRY = "🟦";
  public static final String EMOJI_EXIT_PROFIT = "🟢";
  public static final String EMOJI_EXIT_NEUTRAL = "⚪";
  public static final String EMOJI_EXIT_LOSS = "🔴";
  public static final String EMOJI_TARGET = "🟠";
  public static final String EMOJI_BREAKEVEN = "🤟";
  public static final String EMOJI_HEARTBEAT = "💚";
  public static final String EMOJI_SIGNAL = "🚩";
  public static final String EMOJI_WARNING = "⚠️";
  public static final String EMOJI_ERROR = "❌";
  public static final String EMOJI_SUCCESS = "✅";
  public static final String EMOJI_SYNC = "🔄";
  public static final String EMOJI_WARMUP = "🔥";
  public static final String EMOJI_ROCKET = "🚀";
  public static final String EMOJI_PLUG = "🔌";
  public static final String EMOJI_EOD = "🌙";
  public static final String EMOJI_CONTINUITY = "🔁";
  private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("dd-MMM HH:mm:ss")
    .withZone(ZoneId.of(ConfigProvider.getConfig().getOptionalValue("tradebot.market.timezone", String.class).orElse("Asia/Kolkata")));

  /**
   * Compact HH:mm formatter for candle time-range display, e.g. "09:15 - 09:18".
   */
  private static final DateTimeFormatter RANGE_FMT = DateTimeFormatter.ofPattern("HH:mm")
    .withZone(ZoneId.of(ConfigProvider.getConfig().getOptionalValue("tradebot.market.timezone", String.class).orElse("Asia/Kolkata")));

  public static String formatEntry(
    Instant timestamp,
    String symbol,
    int quantity,
    double price,
    double total,
    int lotSize,
    Integer step,
    Integer totalSteps,
    boolean isContinuity) {
    String fmtTime = TIME_FMT.format(timestamp).toUpperCase();
    String stepSuffix = step != null && totalSteps != null ? String.format(" (Step %d/%d)", step, totalSteps) : "";
    String continuityPrefix = isContinuity ? EMOJI_CONTINUITY + " CONTINUITY | " : "";
    return String.format("%s %s | Entry: %s | %sPurchased %d lots(%d) @ %,.2f | Total: %,d%s",
      EMOJI_ENTRY, fmtTime, symbol, continuityPrefix, quantity, lotSize, price, (long) total, stepSuffix);
  }

  public static String formatTarget(
    Instant timestamp,
    int targetNum,
    String symbol,
    int quantity,
    double price,
    double total,
    int lotSize,
    double actionPnl) {
    String fmtTime = TIME_FMT.format(timestamp).toUpperCase();
    return String.format("%s %s | TARGET_%d Hit: %s | Sold %d lots(%d) @ %,.2f | Total: %,d | Action PnL: %+d",
      EMOJI_TARGET, fmtTime, targetNum, symbol, quantity, lotSize, price, (long) total, (long) actionPnl);
  }

  public static String formatExit(
    Instant timestamp,
    String reason,
    String symbol,
    int quantity,
    double price,
    double total,
    int lotSize,
    double actionPnl,
    double cyclePnl,
    double sessionPnl,
    String reasonDesc) {
    String fmtTime = TIME_FMT.format(timestamp).toUpperCase();
    String emoji = cyclePnl > 0 ? EMOJI_EXIT_PROFIT : (cyclePnl < 0 ? EMOJI_EXIT_LOSS : EMOJI_EXIT_NEUTRAL);
    String descSuffix = reasonDesc != null && !reasonDesc.isEmpty() ? " " + reasonDesc.replace("(", "").replace(")", "") : "";
    return String.format("%s %s | Exit %s:%s | %s | Sold %d lots(%d) @ %,.2f | Total: %,d | Action PnL: %+d | Cycle PnL: %+d | Session PnL: %+d",
      emoji, fmtTime, reason, descSuffix, symbol, quantity, lotSize, price, (long) total, (long) actionPnl, (long) cyclePnl, (long) sessionPnl);
  }

  public static String formatSignal(
    String signalName,
    String reason,
    Instant timestamp,
    int timeframe,
    Map<String, Object> indicators,
    boolean isContinuity,
    String activeDesc,
    String inverseDesc) {
    String fmtTime = TIME_FMT.format(timestamp).toUpperCase();
    String stateStr = formatIndicatorState(indicators);
    String emoji = isContinuity ? EMOJI_CONTINUITY : EMOJI_SIGNAL;
    String prefix = isContinuity ? "Continuity " : "";
    String instrStr = (activeDesc != null && !activeDesc.isEmpty()) || (inverseDesc != null && !inverseDesc.isEmpty())
      ? String.format(" | active:%s, inverse:%s", activeDesc, inverseDesc) : "";
    return String.format("%s %sSignal: %s (%s) | Time: %s | Timeframe: %ds%s | State: %s",
      emoji, prefix, signalName, reason, fmtTime, timeframe, instrStr, stateStr);
  }

  public static String formatHeartbeat(
    String timeDisplay,
    String category,
    Map<String, Object> indicators,
    String tradeDesc,
    String activeDesc,
    String inverseDesc) {
    String stateStr = formatIndicatorState(indicators);
    String instrStr = String.format(" |  trade: %s , active: %s , inverse: %s |",
      tradeDesc != null && !tradeDesc.isEmpty() ? tradeDesc : "None",
      activeDesc != null && !activeDesc.isEmpty() ? activeDesc : "N/A",
      inverseDesc != null && !inverseDesc.isEmpty() ? inverseDesc : "N/A");

    return String.format("%s HEARTBEAT  [%s Candle: %s] %s Indicators: %s",
      EMOJI_HEARTBEAT, category, timeDisplay, instrStr, stateStr);
  }

  /**
   * Formats a candle time-range string, e.g. "09:15 - 09:18".
   * Intended for use by services that previously built this string inline.
   */
  public static String formatTimeRange(Instant start, int durationSec) {
    if (start == null) {
      return "N/A";
    }
    return RANGE_FMT.format(start) + " - " + RANGE_FMT.format(start.plusSeconds(durationSec));
  }

  /**
   * Renders a strategy-agnostic indicator state string from any indicator map.
   * Pairs fast/slow keys with a direction arrow, groups MACD with its signal line,
   * and renders everything else as key=value pairs.
   * <p>
   * NOTE: This method is deliberately strategy-agnostic — it knows nothing about
   * specific indicator names like "nifty-ema-5". Callers should pre-filter the map
   * to only the keys they want displayed.
   */
  public static String formatIndicatorState(Map<String, Object> indicators) {
    if (indicators == null || indicators.isEmpty()) {
      return "N/A";
    }

    // tree: instrument -> is_prev -> indicator_type -> params -> sub_output -> value
    Map<String, Map<Boolean, Map<String, Map<String, Map<String, Object>>>>> data = new java.util.TreeMap<>();

    List<String> instruments = List.of("nifty", "active", "inverse", "ce", "pe", "spot", "trade");

    for (Map.Entry<String, Object> entry : indicators.entrySet()) {
      String k = entry.getKey();
      Object v = entry.getValue();
      String instrument = "other";

      for (String inst : instruments) {
        if (k.startsWith(inst + "-") || k.startsWith(inst + "_")) {
          instrument = inst;
          k = k.substring(inst.length() + 1);
          break;
        }
      }

      String[] partsArr = k.split("-");
      List<String> parts = new ArrayList<>(List.of(partsArr));
      boolean isPrev = false;
      if (parts.contains("prev")) {
        isPrev = true;
        parts.remove("prev");
      }

      if (parts.isEmpty()) {
        continue;
      }

      String indicatorType = parts.getFirst();

      String subOutput = "main";
      String params;
      if (parts.size() > 1 && !isNumeric(parts.getLast())) {
        subOutput = parts.getLast();
        params = String.join("-", parts.subList(1, parts.size() - 1));
      } else if (parts.size() > 1) {
        params = String.join("-", parts.subList(1, parts.size()));
      } else {
        params = "";
      }

      data.computeIfAbsent(instrument, instKey -> new java.util.TreeMap<>())
        .computeIfAbsent(isPrev, prevKey -> new java.util.TreeMap<>())
        .computeIfAbsent(indicatorType, typeKey -> new java.util.TreeMap<>())
        .computeIfAbsent(params, paramKey -> new java.util.TreeMap<>())
        .put(subOutput, v);
    }

    List<String> allInsts = new ArrayList<>();
    for (String inst : instruments) {
      if (data.containsKey(inst)) {
        allInsts.add(inst);
      }
    }
    for (String inst : data.keySet()) {
      if (!instruments.contains(inst)) {
        allInsts.add(inst);
      }
    }

    List<String> formattedGroups = new ArrayList<>();
    formattedGroups.addAll(getFormattedGroupsForPrev(data, allInsts, false));
    formattedGroups.addAll(getFormattedGroupsForPrev(data, allInsts, true));

    return String.join(" | ", formattedGroups);
  }

  private static List<String> getFormattedGroupsForPrev(
    Map<String, Map<Boolean, Map<String, Map<String, Map<String, Object>>>>> data,
    List<String> allInsts,
    boolean targetIsPrev) {

    List<String> groups = new ArrayList<>();
    for (String inst : allInsts) {
      Map<Boolean, Map<String, Map<String, Map<String, Object>>>> instData = data.get(inst);
      if (instData == null || !instData.containsKey(targetIsPrev)) {
        continue;
      }

      List<String> instItems = new ArrayList<>();
      Map<String, Map<String, Map<String, Object>>> typeData = instData.get(targetIsPrev);

      for (String indType : new java.util.TreeSet<>(typeData.keySet())) {
        // Filter out price for secondary instrumentation aliases (active, inverse, other)
        if ("price".equals(indType) && !List.of("nifty", "ce", "pe", "spot", "trade").contains(inst)) {
          continue;
        }

        Map<String, Map<String, Object>> paramsDict = typeData.get(indType);

        List<String> sortedParams = new ArrayList<>(paramsDict.keySet());
        sortedParams.sort(TradeFormatter::compareParams);

        String paramsJoined = String.join(" ~ ", sortedParams);
        String formattedKey = indType + (targetIsPrev ? "-prev" : "") + (paramsJoined.isEmpty() ? "" : " " + paramsJoined);

        List<String> valGroups = new ArrayList<>();
        for (String p : sortedParams) {
          Map<String, Object> subDict = paramsDict.get(p);
          List<String> sortedSubs = new ArrayList<>(subDict.keySet());
          sortedSubs.sort(TradeFormatter::compareSubOutputs);

          List<String> subVals = new ArrayList<>();
          for (String sub : sortedSubs) {
            Object v = subDict.get(sub);
            String vStr = v instanceof Number ? String.format("%.2f", ((Number) v).doubleValue()) : String.valueOf(v);
            subVals.add(vStr);
          }
          valGroups.add(String.join(",", subVals));
        }

        String formattedVals = String.join(" ~ ", valGroups);
        instItems.add(String.format("%s: %s", formattedKey, formattedVals));
      }

      if (!instItems.isEmpty()) {
        groups.add(inst.toUpperCase() + " " + String.join(", ", instItems));
      }
    }
    return groups;
  }

  private static boolean isNumeric(String s) {
    if (s == null || s.isEmpty()) return false;
    return s.matches("-?\\d+(\\.\\d+)?");
  }

  private static int compareParams(String p1, String p2) {
    String[] parts1 = p1.split("-");
    String[] parts2 = p2.split("-");
    int len = Math.min(parts1.length, parts2.length);
    for (int i = 0; i < len; i++) {
      String s1 = parts1[i];
      String s2 = parts2[i];
      if (isNumeric(s1) && isNumeric(s2)) {
        double d1 = Double.parseDouble(s1);
        double d2 = Double.parseDouble(s2);
        if (d1 != d2) return Double.compare(d1, d2);
      } else {
        int cmp = s1.compareTo(s2);
        if (cmp != 0) return cmp;
      }
    }
    return Integer.compare(parts1.length, parts2.length);
  }

  private static int compareSubOutputs(String s1, String s2) {
    Map<String, Integer> order = Map.of("main", 0, "signal", 1, "hist", 2, "upper", 3, "lower", 4);
    return Integer.compare(order.getOrDefault(s1, 99), order.getOrDefault(s2, 99));
  }

  public static String formatSessionStart(String sessionId, String strategyName, String strategyId) {
    return String.format("%s Starting Live Trade Engine | Session: %s%n%s Strategy: %s (%s)",
      EMOJI_ROCKET, sessionId, EMOJI_SIGNAL, strategyName, strategyId);
  }

  public static String formatBreakeven(Instant timestamp, double price) {
    String fmtTime = TIME_FMT.format(timestamp).toUpperCase();
    return String.format("%s %s | Break-Even Triggered! SL moved to Entry (%.2f)",
      EMOJI_BREAKEVEN, fmtTime, price);
  }


  public static String formatConnection(String status, String detail) {
    String emoji = EMOJI_PLUG;
    if ("connected".equalsIgnoreCase(status)) {
      emoji = EMOJI_SUCCESS;
    } else if ("disconnected".equalsIgnoreCase(status)) {
      emoji = EMOJI_WARNING;
    } else if ("connecting".equalsIgnoreCase(status)) {
      emoji = EMOJI_PLUG;
    }

    return String.format("%s %s: %s", emoji, status, detail);
  }

  public static String formatTimestampFull(Instant timestamp) {
    return TIME_FMT.format(timestamp).toUpperCase();
  }

  public static String formatEod(String symbol, double price, Instant timestamp) {
    String timeStr = TIME_FMT.format(timestamp).toUpperCase();
    return String.format("%s %s | End of Day Settlement: %s @ %.2f", EMOJI_EOD, timeStr, symbol, price);
  }

  private TradeFormatter() {
  }
}
