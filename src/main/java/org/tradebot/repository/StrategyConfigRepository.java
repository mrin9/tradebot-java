package org.tradebot.repository;

import static com.mongodb.client.model.Filters.eq;

import com.mongodb.client.MongoCollection;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.bson.types.ObjectId;
import org.tradebot.core.config.MarketConstants;
import org.tradebot.models.StrategyConfig;
import org.tradebot.core.util.MongoUtils;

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
    return getCollection().find(eq("strategyId", strategyId)).first();
  }

  public StrategyConfig findByStrategyId(String strategyId) {
    Document doc = getCollection().find(eq("strategyId", strategyId)).first();
    if (doc == null) {
      return null;
    }

    String name = doc.getString("name");
    int timeframeSeconds = 0;

    // Handle timeframe vs timeframeSeconds normalization
    if (doc.containsKey("timeframeSeconds")) {
      timeframeSeconds = MongoUtils.getInt(doc, "timeframeSeconds");
    } else if (doc.containsKey("timeframe_seconds")) {
      timeframeSeconds = MongoUtils.getInt(doc, "timeframe_seconds");
    } else if (doc.containsKey("timeframe")) {
      timeframeSeconds = MongoUtils.getInt(doc, "timeframe");
    }

    // Default to a safe 300 if not found or accidentally set to 0
    if (timeframeSeconds <= 0) {
      timeframeSeconds = 300;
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

  public List<Document> findAllDocuments() {
    return findAllDocuments(null);
  }

  public List<Document> findAllDocuments(Bson projection) {
    List<Document> docs = new ArrayList<>();
    var find = getCollection().find();
    if (projection != null) {
      find.projection(projection);
    }
    find.forEach(docs::add);
    return docs;
  }

  public Document findByObjectIdOrStrategyId(String id) {
    return findByObjectIdOrStrategyId(id, null);
  }

  public Document findByObjectIdOrStrategyId(String id, Bson projection) {
    Bson filter;
    if (ObjectId.isValid(id)) {
      filter = eq("_id", new ObjectId(id));
    } else {
      filter = eq("strategyId", id);
    }
    var find = getCollection().find(filter);
    if (projection != null) {
      find.projection(projection);
    }
    return find.first();
  }

  public void insert(Document doc) {
    getCollection().insertOne(doc);
  }

  public void update(String id, Document doc) {
    Bson filter;
    if (ObjectId.isValid(id)) {
      filter = eq("_id", new ObjectId(id));
    } else {
      filter = eq("strategyId", id);
    }
    getCollection().replaceOne(filter, doc);
  }

  public void deleteAll() {
    getCollection().deleteMany(new Document());
  }

  public void insertMany(List<Document> docs) {
    getCollection().insertMany(docs);
  }
}
