package org.tradebot.repository;

import static com.mongodb.client.model.Filters.and;
import static com.mongodb.client.model.Filters.eq;
import static com.mongodb.client.model.Filters.gte;
import static com.mongodb.client.model.Filters.lt;
import static com.mongodb.client.model.Filters.lte;
import static com.mongodb.client.model.Sorts.ascending;
import static com.mongodb.client.model.Sorts.descending;

import com.mongodb.bulk.BulkWriteResult;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.UpdateOneModel;
import com.mongodb.client.model.UpdateOptions;
import com.mongodb.client.model.WriteModel;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.jboss.logging.Logger;
import org.tradebot.core.config.MarketConstants;

/**
 * Access to nifty_candle and options_candle historical collections.
 */
@ApplicationScoped
public class CandleRepository {

  @Inject
  MarketConstants constants;

  @Inject
  MongoConnectionManager connectionManager;

  public MongoCollection<Document> getNiftyCollection() {
    return connectionManager.getDatabase().getCollection(constants.getNiftyCandleCollection());
  }

  public MongoCollection<Document> getOptionsCollection() {
    return connectionManager.getDatabase().getCollection(constants.getOptionsCandleCollection());
  }

  public MongoCollection<Document> getCollection(boolean isIndex) {
    return isIndex ? getNiftyCollection() : getOptionsCollection();
  }

  public BulkWriteResult bulkUpsert(String collectionName, List<Map<String, Object>> ticks) {
    if (ticks.isEmpty()) {
      return null;
    }

    MongoCollection<Document> coll = connectionManager.getDatabase().getCollection(collectionName);
    List<WriteModel<Document>> ops = new ArrayList<>();

    for (Map<String, Object> t : ticks) {
      Document filter = new Document("i", t.get("i")).append("t", t.get("t"));
      ops.add(new UpdateOneModel<>(new Document(filter), new Document("$set", new Document(t)), new UpdateOptions().upsert(true)));
    }

    return coll.bulkWrite(ops);
  }

  public long deleteBefore(String collectionName, long timestamp) {
    MongoCollection<Document> coll = connectionManager.getDatabase().getCollection(collectionName);
    return coll.deleteMany(new Document("t", new Document("$lt", timestamp))).getDeletedCount();
  }

  public List<Document> findRecent(String collectionName, long instrumentId, int limit) {
    return findRecentBefore(collectionName, instrumentId, System.currentTimeMillis() / 1000, limit);
  }

  public List<Document> findRecentBefore(String collectionName, long instrumentId, long beforeTimestamp, int limit) {
    MongoCollection<Document> coll = connectionManager.getDatabase().getCollection(collectionName);
    List<Document> results = coll.find(and(eq("i", instrumentId), lt("t", beforeTimestamp)))
      .sort(descending("t"))
      .limit(limit)
      .into(new ArrayList<>())
      .stream()
      .sorted((d1, d2) -> {
        Object t1 = d1.get("t");
        Object t2 = d2.get("t");
        long v1 = t1 instanceof Number ? ((Number) t1).longValue() : 0L;
        long v2 = t2 instanceof Number ? ((Number) t2).longValue() : 0L;
        return Long.compare(v1, v2);
      })
      .toList();

    if (!results.isEmpty()) {
      Object lastTimestamp = results.getLast().get("t");
      long lastTimestampValue = lastTimestamp instanceof Number ? ((Number) lastTimestamp).longValue() : 0L;
      Logger.getLogger(CandleRepository.class).debugf("[CandleRepository] Query before %d returned %d docs. Last t: %d", beforeTimestamp, results.size(), lastTimestampValue);
    }
    return results;
  }

  /**
   * Find candles in a time range for a collection and instrument (sorted by timestamp ascending).
   */
  public List<Document> findByTimeRange(String collectionName, long instrumentId, long startTimestamp, long endTimestamp) {
    MongoCollection<Document> coll = connectionManager.getDatabase().getCollection(collectionName);
    Bson query = and(
      eq("i", instrumentId),
      gte("t", startTimestamp),
      lte("t", endTimestamp)
    );
    return coll.find(query)
      .sort(ascending("t"))
      .into(new ArrayList<>());
  }

  /**
   * Find all candles in a time range for a collection (sorted by timestamp ascending).
   */
  public List<Document> findByTimeRange(String collectionName, long startTimestamp, long endTimestamp) {
    MongoCollection<Document> coll = connectionManager.getDatabase().getCollection(collectionName);
    Bson query = and(
      gte("t", startTimestamp),
      lte("t", endTimestamp)
    );
    return coll.find(query)
      .sort(ascending("t"))
      .into(new ArrayList<>());
  }

  public Document findLatest(String collectionName, long instrumentId) {
    MongoCollection<Document> coll = connectionManager.getDatabase().getCollection(collectionName);
    return coll.find(eq("i", instrumentId))
      .sort(descending("t"))
      .first();
  }

  public boolean hasDataBefore(String collectionName, long instrumentId, long timestamp) {
    MongoCollection<Document> coll = connectionManager.getDatabase().getCollection(collectionName);
    return coll.find(and(eq("i", instrumentId), lt("t", timestamp)))
      .limit(1)
      .first() != null;
  }

  /**
   * Find candles in a time range for nifty collection.
   */
  public List<Document> findNiftyByTimeRange(long startTimestamp, long endTimestamp) {
    return findByTimeRange(constants.getNiftyCandleCollection(), constants.getNiftyInstrumentId(), startTimestamp, endTimestamp);
  }

  /**
   * Find ALL candles in a time range for options collection (used for backtests).
   */
  public List<Document> findOptionsByTimeRange(long startTimestamp, long endTimestamp) {
    return findByTimeRange(constants.getOptionsCandleCollection(), startTimestamp, endTimestamp);
  }

  /**
   * Find candles in a time range for options collection.
   */
  public List<Document> findOptionsByTimeRange(long instrumentId, long startTimestamp, long endTimestamp) {
    return findByTimeRange(constants.getOptionsCandleCollection(), instrumentId, startTimestamp, endTimestamp);
  }
}
