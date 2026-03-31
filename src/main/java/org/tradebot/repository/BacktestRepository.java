package org.tradebot.repository;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.ReplaceOptions;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import org.bson.Document;
import org.tradebot.core.config.MarketConstants;
import org.tradebot.models.Position;

/**
 * Access to the backtest summaries collection.
 */
@ApplicationScoped
public class BacktestRepository {

  @Inject
  MongoConnectionManager connectionManager;

  @Inject
  MarketConstants constants;

  private MongoCollection<Document> getCollection() {
    return connectionManager.getDatabase().getCollection(constants.getBacktestCollection());
  }

  private String formatLocalTime(Instant instant) {
    if (instant == null) return "N/A";
    return ZonedDateTime.ofInstant(instant, ZoneId.of(constants.getTimezone()))
      .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
  }

  public void saveSessionSummary(String sessionId, List<Position> trades, double totalPnL, double initialCapital, Document strategyConfig) {
    List<Document> tradeCycles = new ArrayList<>();
    List<Document> instrumentsTraded = new ArrayList<>();
    java.util.Set<Long> uniqueIds = new java.util.HashSet<>();

    for (Position p : trades) {
      if (uniqueIds.add(p.getInstrumentId())) {
        instrumentsTraded.add(new Document()
          .append("symbol", String.valueOf(p.getInstrumentId()))
          .append("description", p.getDisplaySymbol()));
      }

      Document entry = new Document()
        .append("time", formatLocalTime(p.getEntryTime()))
        .append("price", p.getEntryPrice())
        .append("quantity", p.getInitialQuantity())
        .append("signal", p.getIntent() != null ? p.getIntent().toString() : "UNKNOWN")
        .append("niftyPrice", p.getEntryNiftyPrice())
        .append("isContinuity", p.isContinuity());

      List<Document> targets = new ArrayList<>();
      for (Position.TargetHit hit : p.getTargetHits()) {
        targets.add(new Document()
          .append("step", hit.step())
          .append("time", formatLocalTime(hit.time()))
          .append("price", hit.price())
          .append("quantity", hit.quantity())
          .append("actionPnl", hit.actionPnl())
          .append("niftyPrice", hit.niftyPrice())
          .append("transaction", hit.msg()));
      }

      Document exit = new Document();
      if (p.getExitInfo() != null) {
        Position.ExitInfo ei = p.getExitInfo();
        exit.append("time", formatLocalTime(ei.time()))
          .append("price", ei.price())
          .append("quantity", ei.quantity())
          .append("actionPnl", ei.actionPnl())
          .append("reason", ei.reason())
          .append("reasonDescription", ei.reasonDescription())
          .append("niftyPrice", ei.niftyPrice());
      }

      Document trade = new Document()
        .append("cycleId", p.getCycleId())
        .append("symbol", String.valueOf(p.getInstrumentId()))
        .append("description", p.getDisplaySymbol())
        .append("stopLossPrice", p.getInitialSlPrice())
        .append("cyclePnl", p.getRealizedPnl())
        .append("entry", entry)
        .append("targets", targets)
        .append("exit", exit)
        .append("status", p.getStatus());

      tradeCycles.add(trade);
    }

    Document doc = new Document()
      .append("sessionId", sessionId)
      .append("config", strategyConfig)
      .append("status", "COMPLETED")
      .append("summary", new Document()
        .append("initialCapital", initialCapital)
        .append("finalCapital", initialCapital + totalPnL)
        .append("totalPnl", totalPnL)
        .append("roi", (totalPnL / initialCapital) * 100)
        .append("tradeCount", trades.size()))
      .append("instrumentsTraded", instrumentsTraded)
      .append("tradeCycles", tradeCycles)
      .append("createdAt", formatLocalTime(Instant.now()))
      .append("updatedAt", formatLocalTime(Instant.now()));

    getCollection().replaceOne(new Document("sessionId", sessionId), doc, new ReplaceOptions().upsert(true));
  }
}
