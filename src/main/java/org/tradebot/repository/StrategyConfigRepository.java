package org.tradebot.repository;

import com.mongodb.client.MongoCollection;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.bson.Document;
import org.tradebot.core.config.MarketConstants;
import org.tradebot.models.StrategyConfig;

@ApplicationScoped
public class StrategyConfigRepository {

  @Inject
  MongoConnectionManager connectionManager;

  @Inject
  MarketConstants constants;

  private MongoCollection<Document> getCollection() {
    return connectionManager.getDatabase().getCollection(constants.getStrategyIndicatorCollection());
  }

  public Document findDocumentByStrategyId(String strategyId) {
    return getCollection().find(new Document("strategyId", strategyId)).first();
  }

  public StrategyConfig findByStrategyId(String strategyId) {
    Document doc = getCollection().find(new Document("strategyId", strategyId)).first();
    if (doc == null) {
      return null;
    }

    String name = doc.getString("name");
    int timeframeSeconds = 0;

    // Handle timeframe vs timeframeSeconds
    if (doc.containsKey("timeframe_seconds")) {
      timeframeSeconds = doc.getInteger("timeframe_seconds");
    } else if (doc.containsKey("timeframe")) {
      timeframeSeconds = doc.getInteger("timeframe");
    }

    // Handle Indicators key normalization
    List<Document> indicatorDocs = null;
    if (doc.containsKey("indicators")) {
      indicatorDocs = doc.getList("indicators", Document.class);
    } else if (doc.containsKey("Indicators")) {
      indicatorDocs = doc.getList("Indicators", Document.class);
    }

    List<StrategyConfig.IndicatorDef> defs = new ArrayList<>();
    if (indicatorDocs != null) {
      for (Document indDoc : indicatorDocs) {
        String type = indDoc.getString("type");
        String indicator = indDoc.getString("indicator");
        String instrumentType = indDoc.getString("InstrumentType");
        if (instrumentType == null) {
          instrumentType = indDoc.getString("instrumentType");
        }
        if (instrumentType == null) {
          instrumentType = "SPOT"; // Default
        }

        Map<String, Object> params;
        if (indDoc.containsKey("params")) {
          params = indDoc.get("params", Document.class);
        } else {
          params = new HashMap<>();
        }

        // If type is missing but indicator is present, infer it (ema-20 -> ema)
        if (type == null && indicator != null) {
          String indicatorLower = indicator.toLowerCase();
          if (indicatorLower.contains("-")) {
            type = indicatorLower.split("-")[0];
          } else {
            type = indicatorLower;
          }
        }

        defs.add(new StrategyConfig.IndicatorDef(type, indicator, instrumentType, params));
      }
    }

    return new StrategyConfig(strategyId, name, timeframeSeconds, defs);
  }

  public List<String> getIndicatorStrings(String strategyId) {
    StrategyConfig config = findByStrategyId(strategyId);
    if (config == null) return new ArrayList<>();

    List<String> results = new ArrayList<>();
    for (StrategyConfig.IndicatorDef def : config.indicators()) {
      String prefix = def.instrumentType() != null ? def.instrumentType().toUpperCase() : "SPOT";
      String id = constructIndicatorId(def).toUpperCase();
      results.add(prefix + "-" + id);
    }
    return results;
  }

  private String constructIndicatorId(StrategyConfig.IndicatorDef def) {
    String type = def.type().toLowerCase();
    Map<String, Object> params = def.params();

    if (Arrays.asList("rsi", "ema", "sma", "atr", "vwap", "obv").contains(type)) {
      int period = params != null && params.containsKey("period") ? ((Number) params.get("period")).intValue() : 14;
      return type + "-" + period;
    }
    return type;
  }
}
