package org.tradebot.events;

import org.tradebot.models.Candle;

/**
 * Event fired by the CandleResamplingService when an interval bucket closes.
 */
public record ResampledCandleEvent(Candle closedCandle, boolean warmupPhase) {

  public ResampledCandleEvent(Candle closedCandle) {
    this(closedCandle, false);
  }

  @Override
  public String toString() {
    return "ResampledCandleEvent{"
      + "closedCandle=" + closedCandle
      + '}';
  }
}
