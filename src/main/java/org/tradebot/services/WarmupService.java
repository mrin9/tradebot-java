package org.tradebot.services;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.stream.Collectors;
import org.bson.Document;
import org.jboss.logging.Logger;
import org.tradebot.core.config.MarketConstants;
import org.tradebot.core.config.TradeConfig;
import org.tradebot.core.util.MongoUtils;
import org.tradebot.models.Candle;
import org.tradebot.repository.CandleRepository;
import org.tradebot.utils.EpochConversionUtil;
import org.tradebot.xts.XtsSessionManager;

@ApplicationScoped
public class WarmupService {
  private static final Logger LOG = Logger.getLogger(WarmupService.class);

  @Inject
  CandleRepository candleRepository;

  @Inject
  DataSyncService dataSyncService;

  @Inject
  MarketConstants constants;

  @Inject
  TradeConfig tradeConfig;

  @Inject
  XtsSessionManager sessionManager;

  public List<Candle> runWarmup(long instrumentId, boolean isIndex) {
    return runWarmup(instrumentId, isIndex, null, 0);
  }

  public List<Candle> runWarmup(long instrumentId, boolean isIndex, Instant before, int limit) {
    if (limit <= 0) {
      limit = constants.getWarmupCandles();
    }
    String collection = candleRepository.getCollection(isIndex).getNamespace().getCollectionName();

    LOG.debugf("Running warmup for instrument %d (limit: %d, before: %s)...", instrumentId, limit, before);

    List<Document> candleDocuments;
    if (before != null) {
      candleDocuments = candleRepository.findRecentBefore(collection, instrumentId, before.getEpochSecond(), limit);
    } else {
      candleDocuments = candleRepository.findRecent(collection, instrumentId, limit);
    }

    if (candleDocuments.size() < limit * 0.8) { // Threshold for "insufficient" data
      if (tradeConfig.isVerbose()) {
        LOG.warnf("Insufficient data in DB for %d (found %d, need %d). Triggering XTS API sync...",
          instrumentId, candleDocuments.size(), limit);
      }

      ZonedDateTime end = before != null ? before.atZone(EpochConversionUtil.MARKET_TZ)
        : ZonedDateTime.now(EpochConversionUtil.MARKET_TZ);
      ZonedDateTime start = end.minusMinutes(limit + 60); // Extra buffer

      try {
        if (tradeConfig.isBacktestMode() && !sessionManager.getMarketClient().isAuthenticated()) {
          // XTS is down or login failed, skip sync in backtest mode to avoid noisy errors
          return candleDocuments.stream().map(this::docToCandle).collect(Collectors.toList());
        }

        dataSyncService.syncHistory(instrumentId, start, end, isIndex);
        // Refresh docs from DB
        if (before != null) {
          candleDocuments = candleRepository.findRecentBefore(collection, instrumentId, before.getEpochSecond(), limit);
        } else {
          candleDocuments = candleRepository.findRecent(collection, instrumentId, limit);
        }
      } catch (Exception e) {
        LOG.error("Failed to sync history from XTS API", e);
      }
    }

    return candleDocuments.stream().map(this::docToCandle).collect(Collectors.toList());
  }

  private Candle docToCandle(Document candleDocument) {
    Candle candle = new Candle();

    candle.setInstrumentId(MongoUtils.getLong(candleDocument, "i"));
    candle.setTimestamp(Instant.ofEpochSecond(MongoUtils.getLong(candleDocument, "t")));

    candle.setOpen(candleDocument.getDouble("o"));
    candle.setHigh(candleDocument.getDouble("h"));
    candle.setLow(candleDocument.getDouble("l"));
    candle.setClose(candleDocument.getDouble("c"));
    candle.setVolume(candleDocument.get("v") instanceof Number ? ((Number) candleDocument.get("v")).longValue() : 0L);
    return candle;
  }
}
