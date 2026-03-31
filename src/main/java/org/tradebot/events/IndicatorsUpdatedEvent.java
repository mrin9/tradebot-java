package org.tradebot.events;

import java.time.Instant;
import java.util.Map;

/**
 * Event fired by the IndicatorService after indicators (EMA, Supertrend)
 * have been re-calculated based on a resampled candle close.
 */
public record IndicatorsUpdatedEvent(long instrumentId, Map<String, Object> latestIndicators, Instant timestamp,
                                     boolean warmupPhase) {

  public IndicatorsUpdatedEvent(long instrumentId, Map<String, Object> latestIndicators, Instant timestamp) {
    this(instrumentId, latestIndicators, timestamp, false);
  }

  @Override
  public String toString() {
    return "IndicatorsUpdatedEvent{"
      + "instrumentId=" + instrumentId
      + ", latestIndicatorsSize=" + (latestIndicators != null ? latestIndicators.size() : 0)
      + '}';
  }
}
