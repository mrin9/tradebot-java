package org.tradebot.repository;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.Instant;
import org.bson.Document;
import org.tradebot.core.config.MarketConstants;
import org.tradebot.models.Position;

/**
 * Access to papertrade (and livetrade summaries) collections.
 */
@ApplicationScoped
public class TradeRepository {

  @Inject
  MongoConnectionManager connectionManager;

  @Inject
  MarketConstants constants;

  public void recordTradeEvent(
    String mode,
    String sessionId,
    String eventType,
    Position pos,
    double niftyPrice,
    String msg,
    double actionPnl,
    double sessionRealizedPnl,
    Instant timestamp) {

    if ("backtest".equalsIgnoreCase(mode)) {
      return;
    }

    Document event = new Document()
      .append("sessionId", sessionId)
      .append("cycleId", pos.getCycleId())
      .append("type", eventType.toUpperCase())
      .append("time", timestamp.toString())
      .append("symbol", String.valueOf(pos.getInstrumentId()))
      .append("description", pos.getDisplaySymbol())
      .append("price", pos.getCurrentPrice())
      .append("quantity", pos.getRemainingQuantity())
      .append("pnl", actionPnl)
      .append("cyclePnL", pos.getRealizedPnl())
      .append("totalPnL", sessionRealizedPnl)
      .append("niftyPrice", niftyPrice)
      .append("msg", msg != null && !msg.isEmpty() ? msg : eventType + " for " + pos.getInstrumentId())
      .append("isContinuity", pos.isContinuity());

    connectionManager.getDatabase()
      .getCollection(constants.getPapertradeCollection())
      .insertOne(event);
  }
}
