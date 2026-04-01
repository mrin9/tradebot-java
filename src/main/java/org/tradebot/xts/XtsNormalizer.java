package org.tradebot.xts;

import com.mongodb.client.MongoCollection;
import io.vertx.core.json.JsonObject;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.bson.Document;
import org.jboss.logging.Logger;
import org.tradebot.core.config.MarketConstants;
import org.tradebot.models.Instrument;
import org.tradebot.repository.MasterDataRepository;
import org.tradebot.utils.EpochConversionUtil;

public class XtsNormalizer {

  private static final List<String> XTS_EQUITY_HEADERS = Arrays.asList(
    "exchangeSegment", "exchangeInstrumentID", "instrumentTypeNum", "name",
    "description", "series", "nameWithSeries", "instrumentID", "priceBandHigh",
    "priceBandLow", "freezeQty", "tickSize", "lotSize", "multiplier",
    "displayName", "ISIN", "priceNumerator", "priceDenominator");

  private static final List<String> XTS_FO_HEADERS = Arrays.asList(
    "exchangeSegment", "exchangeInstrumentID", "instrumentTypeNum", "name",
    "description", "series", "nameWithSeries", "instrumentID", "priceBandHigh",
    "priceBandLow", "freezeQty", "tickSize", "lotSize", "multiplier",
    "underlyingInstrumentId", "underlyingIndexName", "contractExpiration",
    "strikePrice", "optionType", "displayName", "priceNumerator", "priceDenominator");

  public static long getInstrumentId(MasterDataRepository repository, MarketConstants constants, String identifier) {
    try {
      return Long.parseLong(identifier);
    } catch (NumberFormatException e) {
      // ignore
    }

    String upper = identifier.toUpperCase();
    if (Arrays.asList("NIFTY", "NIFTY 50", "NIFTY50", "NIFTY_50").contains(upper)) {
      return constants.getNiftyInstrumentId();
    }

    Instrument inst = repository.findByDescription(identifier);
    if (inst == null) {
      inst = repository.findBySymbol(identifier);
    }

    if (inst != null) {
      return inst.getId();
    }

    throw new IllegalArgumentException("Instrument not found for identifier: " + identifier);
  }

  public static long getInstrumentId(MongoCollection<Document> collection, String identifier, long niftyId) {
    try {
      return Long.parseLong(identifier);
    } catch (NumberFormatException e) {
      // ignore
    }

    String upper = identifier.toUpperCase();
    if (Arrays.asList("NIFTY", "NIFTY 50", "NIFTY50", "NIFTY_50").contains(upper)) {
      return niftyId;
    }

    Document query = new Document("$or", Arrays.asList(
      new Document("description", identifier),
      new Document("name", identifier),
      new Document("nameWithSeries", identifier)
    ));

    Document doc = collection.find(query).first();
    if (doc != null) {
      Object id = doc.get("exchangeInstrumentID");
      return id instanceof Number ? ((Number) id).longValue() : 0L;
    }

    throw new IllegalArgumentException("Instrument not found for identifier: " + identifier);
  }

  public static Map<String, Object> parseXtsMasterLine(String line) {
    if (line == null || line.trim().isEmpty()) {
      return null;
    }

    String[] segments = line.trim().split("\\|");
    if (segments.length < 2) {
      return null;
    }

    String segment = segments[0];
    List<String> headers = "NSECM".equals(segment) ? XTS_EQUITY_HEADERS
      : ("NSEFO".equals(segment) ? XTS_FO_HEADERS : new ArrayList<>());

    Map<String, Object> doc = new HashMap<>();
    for (int i = 0; i < segments.length; i++) {
      String header = i < headers.size() ? headers.get(i) : "field_" + i;
      String fieldValue = segments[i].trim();

      if (fieldValue.isEmpty() || "NA".equalsIgnoreCase(fieldValue)) {
        doc.put(header, null);
      } else {
        try {
          if (fieldValue.contains(".") || fieldValue.toLowerCase().contains("e")) {
            doc.put(header, Double.parseDouble(fieldValue));
          } else {
            doc.put(header, Long.parseLong(fieldValue));
          }
        } catch (NumberFormatException e) {
          doc.put(header, fieldValue);
        }
      }
    }
    return doc;
  }

  public static List<Map<String, Object>> parseXtsMasterData(String content) {
    List<Map<String, Object>> results = new ArrayList<>();
    if (content == null) {
      return results;
    }

    String[] lines = content.trim().split("\n");
    for (String line : lines) {
      Map<String, Object> parsed = parseXtsMasterLine(line);
      if (parsed != null) {
        results.add(parsed);
      }
    }
    return results;
  }

  public static JsonObject parseCustomXtsString(String data) {
    JsonObject result = new JsonObject();
    try {
      String[] segments = data.split(",");
      for (String segment : segments) {
        if (segment.contains(":")) {
          String[] keyValue = segment.split(":", 2);
          String value = keyValue[1];
          try {
            if (value.contains(".")) {
              result.put(keyValue[0], Double.parseDouble(value));
            } else if (value.contains("_")) {
              result.put(keyValue[0], value);
            } else {
              result.put(keyValue[0], Long.parseLong(value));
            }
          } catch (NumberFormatException e) {
            result.put(keyValue[0], value);
          }
        } else {
          result.put(segment, true);
        }
      }
    } catch (Exception e) {
      result.put("raw", data);
    }
    return result;
  }

  public static JsonObject normalizeRawSocketData(Object rawData) {
    switch (rawData) {
      case null -> {
        return null;
      }
      case String jsonString -> {
        if (jsonString.startsWith("{") || jsonString.startsWith("[")) {
          try {
            return new JsonObject(jsonString);
          } catch (Exception e) {
            // fall through
          }
        }
        return parseCustomXtsString(jsonString);
      }
      case Map map1 -> {
        @SuppressWarnings("unchecked")
        Map<String, Object> map = (Map<String, Object>) rawData;
        return new JsonObject(map);
      }
      case JsonObject entries -> {
        return entries;
      }
      default -> {
      }
    }
    return new JsonObject().put("raw", rawData.toString());
  }

  public static JsonObject normalizeXtsEvent(String eventType, Object rawSocketData) {
    JsonObject normalizedData = normalizeRawSocketData(rawSocketData);
    if (normalizedData == null) {
      return null;
    }

    if (eventType == null || eventType.contains("1501") || eventType.contains("1512")
      || eventType.contains("1502")) {
      return normalize1501TickEvent(normalizedData);
    } else if (eventType.contains("1505")) {
      return normalize1505CandleEvent(normalizedData);
    }
    return normalize1501TickEvent(normalizedData);
  }

  private static Object getVal(JsonObject data, String longKey, String shortKey) {
    String[] wrappers = {"Touchline", "BarData"};
    for (String wrapper : wrappers) {
      if (data.containsKey(wrapper)) {
        JsonObject inner = data.getJsonObject(wrapper);
        if (inner.containsKey(longKey)) {
          return inner.getValue(longKey);
        }
        if (inner.containsKey(shortKey)) {
          return inner.getValue(shortKey);
        }
      }
    }
    if (data.containsKey(longKey)) {
      return data.getValue(longKey);
    }
    return data.getValue(shortKey);
  }

  public static JsonObject normalize1501TickEvent(JsonObject data) {
    Object instrumentIdObj = getVal(data, "ExchangeInstrumentID", "i");
    if (instrumentIdObj == null) {
      instrumentIdObj = data.getValue("t", 0L);
    }

    long instrumentId = 0;
    if (instrumentIdObj instanceof Number) {
      instrumentId = ((Number) instrumentIdObj).longValue();
    } else {
      String s = instrumentIdObj.toString();
      if (s.contains("_")) {
        s = s.substring(s.lastIndexOf("_") + 1);
      }
      try {
        instrumentId = Long.parseLong(s);
      } catch (Exception ignored) {
      }
    }

    Object lastTradedPrice = getVal(data, "LastTradedPrice", "ltp");
    Object rawTsObj = getVal(data, "ExchangeTimeStamp", "ltt");
    if (rawTsObj == null) {
      rawTsObj = getVal(data, "LastTradedTime", "lut");
    }
    if (rawTsObj == null) {
      rawTsObj = getVal(data, "LastUpdateTime", "lut");
    }

    long rawTs = rawTsObj instanceof Number ? ((Number) rawTsObj).longValue() : 0L;
    Instant utcInstant = EpochConversionUtil.socketTimestampToInstant(rawTs);

    assert utcInstant != null;
    return new JsonObject()
      .put("i", instrumentId)
      .put("t", rawTs)
      .put("isoDt", utcInstant.toString())
      .put("p", lastTradedPrice instanceof Number ? ((Number) lastTradedPrice).doubleValue() : 0.0)
      .put("v", 0)// Placeholder
      .put("q", 0); // Placeholder
  }

  public static JsonObject normalize1505CandleEvent(JsonObject data) {
    Object instrumentId = getVal(data, "ExchangeInstrumentID", "i");
    Object rawTsObj = getVal(data, "Timestamp", "t");
    long rawTs = rawTsObj instanceof Number ? ((Number) rawTsObj).longValue() : 0L;
    Instant utcInstant = EpochConversionUtil.socketTimestampToInstant(rawTs);

    return new JsonObject()
      .put("i", instrumentId instanceof Number ? ((Number) instrumentId).longValue() : 0L)
      .put("t", rawTs)
      .put("isoDt", utcInstant.toString())
      .put("o", getDouble(data, "Open", "o"))
      .put("h", getDouble(data, "High", "h"))
      .put("l", getDouble(data, "Low", "l"))
      .put("c", getDouble(data, "Close", "c"))
      .put("v", getDouble(data, "Volume", "v"));
  }

  public static List<Map<String, Object>> parseOhlcString(String ohlcStr, long instrumentId) {
    List<Map<String, Object>> ticks = new ArrayList<>();
    if (ohlcStr == null || ohlcStr.isEmpty()) {
      return ticks;
    }

    String[] candles = ohlcStr.split(",");
    for (String candle : candles) {
      if (candle == null || candle.isEmpty()) {
        continue;
      }

      try {
        String[] parts = candle.split("\\|");
        if (parts.length < 6) {
          continue;
        }

        // Format: Timestamp|Open|High|Low|Close|Volume|OI|
        long tickTs = Long.parseLong(parts[0]);
        Instant instant = EpochConversionUtil.restTimestampToInstant(tickTs);

        Map<String, Object> tick = new HashMap<>();
        tick.put("i", instrumentId);
        tick.put("t", tickTs);
        tick.put("isoDt", instant.toString());
        tick.put("o", Double.parseDouble(parts[1]));
        tick.put("h", Double.parseDouble(parts[2]));
        tick.put("l", Double.parseDouble(parts[3]));
        tick.put("c", Double.parseDouble(parts[4]));
        tick.put("p", Double.parseDouble(parts[4])); // Close as price
        tick.put("v", Long.parseLong(parts[5]));

        ticks.add(tick);
      } catch (Exception e) {
        Logger.getLogger(XtsNormalizer.class).debugf("Skipping malformed candle string: %s. Error: %s", candle, e.getMessage());
      }
    }
    return ticks;
  }

  private static Double getDouble(JsonObject data, String longKey, String shortKey) {
    Object value = getVal(data, longKey, shortKey);
    if (value instanceof Number) {
      return ((Number) value).doubleValue();
    }
    return 0.0;
  }

  private XtsNormalizer() {
  }
}
