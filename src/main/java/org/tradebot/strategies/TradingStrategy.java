package org.tradebot.strategies;

import java.util.Map;
import org.tradebot.models.Candle;
import org.tradebot.models.Position;
import org.tradebot.models.enums.SignalType;

public interface TradingStrategy {
  /**
   * Determine if a new position should be opened.
   *
   * @param current    The latest closed candle.
   * @param indicators Map of indicator shorthand IDs to their current values.
   * @return Entry signal (LONG, SHORT) or NEUTRAL if no entry.
   */
  SignalType shouldEnter(Candle current, Map<String, Double> indicators);

  /**
   * Determine if an existing position should be closed based on strategy rules.
   *
   * @param pos        The active position.
   * @param current    The latest candle (real-time or closed).
   * @param indicators Map of indicators.
   * @return true if strategy rules dictate an exit.
   */
  boolean shouldExit(Position pos, Candle current, Map<String, Double> indicators);
}
