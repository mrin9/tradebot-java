package org.tradebot.services;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;
import org.tradebot.core.config.MarketConstants;
import org.tradebot.core.config.TradeConfig;
import org.tradebot.events.MarketTickEvent;
import org.tradebot.events.ResampledCandleEvent;
import org.tradebot.models.Candle;
import org.tradebot.utils.TradeFormatter;

/**
 * Listens to incoming ticks, aggregates them into the current timeframe bucket,
 * and fires ResampledCandleEvent when the bucket is closed.
 */
@ApplicationScoped
public class CandleResamplingService {

  private static final Logger LOG = Logger.getLogger(CandleResamplingService.class);
  private final Map<Long, Candle> currentCandles = new ConcurrentHashMap<>();
  private final Map<Long, Long> lastPeriodStarts = new ConcurrentHashMap<>();
  @Inject
  Event<ResampledCandleEvent> resampledCandlePublisher;
  @ConfigProperty(name = "tradebot.strategy.interval.seconds", defaultValue = "300")
  int intervalSeconds;
  @Inject
  TradeConfig tradeConfig;

  @Inject
  MarketConstants constants;

  public void onMarketTick(@Observes MarketTickEvent tickEvent) {
    Candle tick = tickEvent.tickData();
    if (tick == null || tick.getTimestamp() == null) {
      return;
    }

    long instrumentId = tick.getInstrumentId();
    long timestampSec = tick.getTimestamp().getEpochSecond();

    // Ghost Candle Fix: Skip 0-volume quote updates (Touchline 1501) for non-SPOT instruments.
    // If we don't have an active candle, we only start one if there's actual trade volume.
    if (tick.getVolume() == 0 && instrumentId != constants.getNiftyInstrumentId() && !currentCandles.containsKey(instrumentId)) {
      return;
    }

    if (intervalSeconds <= 0) {
      return;
    }

    long periodStart = (timestampSec / intervalSeconds) * intervalSeconds;

    Long lastPeriodStart = lastPeriodStarts.get(instrumentId);
    if (lastPeriodStart != null && periodStart != lastPeriodStart) {
      Candle currentCandle = currentCandles.get(instrumentId);
      if (currentCandle != null) {
        currentCandle.setFinal(true);

        if (!tickEvent.isWarmupPhase()) {
          LOG.debug(String.format("💡 Finalizing %dm Candle for %d | Close: %f", intervalSeconds / 60, instrumentId, currentCandle.getClose()));
        }

        resampledCandlePublisher.fire(new ResampledCandleEvent(currentCandle, tickEvent.isWarmupPhase()));

        currentCandles.remove(instrumentId);
      }
    }

    lastPeriodStarts.put(instrumentId, periodStart);

    Candle currentCandle = currentCandles.get(instrumentId);
    if (currentCandle == null) {
      currentCandle = new Candle();
      currentCandle.setInstrumentId(instrumentId);
      currentCandle.setTimestamp(Instant.ofEpochSecond(periodStart));
      currentCandle.setOpen(tick.getOpen() != 0 ? tick.getOpen() : tick.getClose());
      currentCandle.setHigh(tick.getHigh() != 0 ? tick.getHigh() : tick.getClose());
      currentCandle.setLow(tick.getLow() != 0 ? tick.getLow() : tick.getClose());
      currentCandle.setClose(tick.getClose());
      currentCandle.setVolume(tick.getVolume());
      currentCandle.setFinal(false);
      currentCandles.put(instrumentId, currentCandle);
    } else {
      double high = tick.getHigh() != 0 ? tick.getHigh() : tick.getClose();
      double low = tick.getLow() != 0 ? tick.getLow() : tick.getClose();
      currentCandle.setHigh(Math.max(currentCandle.getHigh(), high));
      currentCandle.setLow(Math.min(currentCandle.getLow(), low));
      currentCandle.setClose(tick.getClose());
      currentCandle.setVolume(currentCandle.getVolume() + tick.getVolume());
    }
  }

  /**
   * Forces the finalization of the current candle for a specific instrument.
   * Used for synchronizing CE/PE candles with the SPOT candle.
   */
  public void flush(long instrumentId, long forcedPeriodStart) {
    Candle currentCandle = currentCandles.get(instrumentId);
    Long lastPeriodStart = lastPeriodStarts.get(instrumentId);

    if (currentCandle != null && lastPeriodStart != null && lastPeriodStart < forcedPeriodStart) {
      currentCandle.setFinal(true);
      if (tradeConfig != null && tradeConfig.isVerbose()) {
        String formattedTime = TradeFormatter.formatTimestampFull(Instant.ofEpochSecond(forcedPeriodStart));
        LOG.infof("🔄 Flushing %dm Candle for %d at %s (Forced by synchronization)",
          intervalSeconds / 60, instrumentId, formattedTime);
      }

      resampledCandlePublisher.fire(new ResampledCandleEvent(currentCandle, false));
      currentCandles.remove(instrumentId);
      lastPeriodStarts.put(instrumentId, forcedPeriodStart);
    }
  }

  // Test Helper
  public void setIntervalSeconds(int intervalSeconds) {
    if (intervalSeconds <= 0) {
      LOG.warn("Interval seconds set to 0 or negative. Resampling will be disabled or fall back to default.");
    }
    this.intervalSeconds = intervalSeconds;
    this.currentCandles.clear();
    this.lastPeriodStarts.clear();
  }

  // Test Helper
  public Candle getCurrentCandle(long instrumentId) {
    return currentCandles.get(instrumentId);
  }
}
