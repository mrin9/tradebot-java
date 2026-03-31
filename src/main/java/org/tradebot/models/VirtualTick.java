package org.tradebot.models;

/**
 * Represents a single tick event during market data simulation/replay.
 * Each 1-minute candle is exploded into multiple VirtualTicks to simulate
 * intra-minute price movement during backtesting.
 *
 * @param timestamp    The epoch second when this tick occurred
 * @param instrumentId The instrument ID (NIFTY, CE, PE)
 * @param price        The price at this tick
 * @param priority     Execution order (0=Options, 1=Spot). Options are processed before Spot at the same timestamp.
 * @param isLast       Whether this is the last tick of a source candle
 * @param volume       The volume at this tick
 */
public record VirtualTick(
  long timestamp,
  long instrumentId,
  double price,
  int priority,
  boolean isLast,
  long volume
) {
}
