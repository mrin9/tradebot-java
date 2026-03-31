package org.tradebot.events;

import org.tradebot.models.Candle;

/**
 * Event fired when a tick (or incoming raw candle) is received and fully parsed.
 * This is the entry point for real-time reactivity in the engine.
 *
 * @param isWarmupPhase To allow strategies to differentiate between warmup and live states
 */
public record MarketTickEvent(Candle tickData, boolean isWarmupPhase) {

  @Override
  public String toString() {
    return "MarketTickEvent{"
      + "tickData=" + tickData
      + ", isWarmupPhase=" + isWarmupPhase
      + '}';
  }
}
