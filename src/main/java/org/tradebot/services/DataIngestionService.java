package org.tradebot.services;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;
import org.tradebot.core.config.MarketConstants;
import org.tradebot.core.config.TradeConfig;
import org.tradebot.core.logging.StructuredLogger;
import org.tradebot.events.MarketTickEvent;
import org.tradebot.models.Candle;

/**
 * Entry point for raw market data (ticks or base candles).
 * Orchestrates real-time risk checks, drift detection, and resampling.
 */
@ApplicationScoped
public class DataIngestionService {

  @Inject
  Event<MarketTickEvent> tickEventPublisher;

  @Inject
  StructuredLogger logger;

  @Inject
  PositionManager positionManager;

  @Inject
  MarketConstants constants;

  @Inject
  TradeConfig tradeConfig;

  public void processRawTick(Candle candle, boolean isWarmup, boolean triggerDrift) {
    if (candle == null) {
      return;
    }

    long instrumentId = candle.getInstrumentId();
    String source = (tradeConfig != null && tradeConfig.getPriceSource() != null) 
                    ? tradeConfig.getPriceSource().toLowerCase() : "close";
    
    double price = "open".equals(source) ? candle.getOpen() : candle.getClose();
    
    logger.debug("Received market tick", "instrumentId", instrumentId, "price", price, "warmup", isWarmup);

    // 1. Removed dynamic Drift Detection

    // 2. Real-time Risk Checks (SL/TP)
    if (!isWarmup) {
      positionManager.updateRealtimePricing(new MarketTickEvent(candle, false));
    }

    // 3. Forward to Resamplers and other observers
    tickEventPublisher.fire(new MarketTickEvent(candle, isWarmup));
  }
}
