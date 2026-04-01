package org.tradebot.services;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;
import org.bson.Document;
import org.jboss.logging.Logger;
import org.tradebot.core.TradeFlowManager;
import org.tradebot.core.config.MarketConstants;
import org.tradebot.core.util.MongoUtils;
import org.tradebot.models.Candle;
import org.tradebot.models.Position;
import org.tradebot.models.VirtualTick;
import org.tradebot.repository.CandleRepository;
import org.tradebot.utils.TradeFormatter;

@ApplicationScoped
public class BacktestService {

  private static final Logger LOG = Logger.getLogger(BacktestService.class);

  @Inject
  CandleRepository candleRepository;

  @Inject
  DataIngestionService ingestionService;

  @Inject
  MarketConstants constants;

  @Inject
  TradeFlowManager orchestrator;

  @Inject
  PositionManager positionManager;

  @Inject
  org.tradebot.core.config.TradeConfig config;

  public java.util.Map<String, Double> runBacktest(Instant start, Instant end) {
    orchestrator.setBacktestMode(true);
    java.util.Map<String, Double> dailyPnlMap = new java.util.TreeMap<>();

    long days = Duration.between(start, end).toDays();
    if (days == 0) {
      days = 1;
    }
    LOG.infof("🧪 DB Mode Backtest Started: %d days.", days);

    long startTimeSeconds = start.getEpochSecond();
    long endTimeSeconds = end.getEpochSecond();

    List<Document> niftyDocs = candleRepository.findNiftyByTimeRange(startTimeSeconds, endTimeSeconds);
    List<Document> optionsDocs = candleRepository.findOptionsByTimeRange(startTimeSeconds, endTimeSeconds);

    LOG.infof("📁 Loaded %d NIFTY and %d Options candles into memory cache.", niftyDocs.size(), optionsDocs.size());

    // PriorityQueue to sort globally by timestamp first, then priority (Options =
    // 0, Spot = 1)
    PriorityQueue<VirtualTick> eventQueue = new PriorityQueue<>(
      Comparator.comparingLong(VirtualTick::timestamp)
        .thenComparingInt(VirtualTick::priority));

    // Explode NIFTY (Priority 1)
    for (Document candleDocument : niftyDocs) {
      explodeCandleToTick(candleDocument, 1, eventQueue);
    }

    // Explode Options (Priority 0)
    for (Document candleDocument : optionsDocs) {
      explodeCandleToTick(candleDocument, 0, eventQueue);
    }

    LOG.infof("Generated %d virtual ticks. Replaying...", eventQueue.size());

    int count = 0;
    double lastEodPnl = 0.0;
    LocalDate lastProcessedDate = null;

    while (!eventQueue.isEmpty()) {
      VirtualTick virtualTick = eventQueue.poll();
      Instant tickTime = Instant.ofEpochSecond(virtualTick.timestamp());
      LocalDate currentDate = tickTime.atZone(ZoneId.systemDefault()).toLocalDate();

      if (lastProcessedDate != null && !currentDate.equals(lastProcessedDate)) {
        double dailyPnl = positionManager.getSessionRealizedPnl() - lastEodPnl;
        LOG.infof("Day %s PnL: %,.0f | Total: %,.0f",
          lastProcessedDate, dailyPnl, positionManager.getSessionRealizedPnl());
        dailyPnlMap.put(lastProcessedDate.toString(), dailyPnl);
        lastEodPnl = positionManager.getSessionRealizedPnl();
      }

      if (lastProcessedDate == null || !currentDate.equals(lastProcessedDate)) {
        LOG.infof("📅 Trading Day: %s", currentDate);
        orchestrator.resetSession();
      }
      lastProcessedDate = currentDate;

      Candle tick = new Candle();
      tick.setInstrumentId(virtualTick.instrumentId());
      tick.setTimestamp(tickTime);
      tick.setOpen(virtualTick.price());
      tick.setHigh(virtualTick.price());
      tick.setLow(virtualTick.price());
      tick.setClose(virtualTick.price());
      tick.setVolume(virtualTick.volume());

      ingestionService.processRawTick(tick, false, virtualTick.isLast());

      count++;
      if (count % 10000 == 0) {
        LOG.debugf("Replay progress: %,d ticks emitted. Current time: %s",
          count, TradeFormatter.formatTimestampFull(tick.getTimestamp()));
      }
    }

    // Final day breakup (before settlement)
    if (lastProcessedDate != null) {
      double dailyPnl = positionManager.getSessionRealizedPnl() - lastEodPnl;
      LOG.infof("Day %s PnL: %,.0f | Total: %,.0f",
        lastProcessedDate, dailyPnl, positionManager.getSessionRealizedPnl());
      dailyPnlMap.put(lastProcessedDate.toString(), dailyPnl);
    }

    LOG.infof("REPLAY COMPLETE. Total: %,d Ticks", count);


    // EOD Settlement
    List<Long> activeIds = positionManager.getActivePositionIds();
    if (!activeIds.isEmpty()) {
      LOG.info("🌙 Reached End of Backtest Data. Settling open positions...");
      for (Long instrumentId : activeIds) {
        Position currentPosition = positionManager.getActivePosition(instrumentId);
        if (currentPosition != null) {
          positionManager.handleEod(instrumentId, currentPosition.getCurrentPrice(), Instant.ofEpochSecond(endTimeSeconds));
        }
      }
    }

    double totalPnl = positionManager.getSessionRealizedPnl();
    double roi = (totalPnl / config.getBudget()) * 100.0;
    int cycles = positionManager.getTradesHistory().size();

    LOG.infof("========================================");
    LOG.infof("BACKTEST COMPLETE | Total PnL: %,.2f | ROI: %.2f%%", totalPnl, roi);
    LOG.infof("Total Cycles: %d (Total Trades: %d | Entries: %d | Exits: %d)", 
      cycles, positionManager.getEntryCount() + positionManager.getExitCount(), 
      positionManager.getEntryCount(), positionManager.getExitCount());
    LOG.infof("========================================");
    
    return dailyPnlMap;
  }

  private void explodeCandleToTick(Document candleDocument, int priority, PriorityQueue<VirtualTick> queue) {
    long baseTimestamp = MongoUtils.getLong(candleDocument, "t");
    long instrumentId = MongoUtils.getLong(candleDocument, "i");

    double open = MongoUtils.getDouble(candleDocument, "o");
    double high = MongoUtils.getDouble(candleDocument, "h");
    double low = MongoUtils.getDouble(candleDocument, "l");
    double close = MongoUtils.getDouble(candleDocument, "c");
    long totalVolume = MongoUtils.getLong(candleDocument, "v");
    long tickVolume = Math.max(1, totalVolume / 4);

    long minuteStartTime = baseTimestamp - 59;

    // 1 min candle exploded to 4 ticks simulating price movement
    queue.add(new VirtualTick(minuteStartTime, instrumentId, open, priority, false, tickVolume)); // 0s
    queue.add(new VirtualTick(minuteStartTime + 15, instrumentId, high, priority, false, tickVolume)); // 15s
    queue.add(new VirtualTick(minuteStartTime + 30, instrumentId, low, priority, false, tickVolume)); // 30s
    queue.add(new VirtualTick(baseTimestamp, instrumentId, close, priority, true, tickVolume)); // 59s (Last)
  }
}
