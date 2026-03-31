package org.tradebot.models;

import java.time.Instant;
import org.tradebot.models.enums.SignalType;

/**
 * Unified payload passed from StrategyEngine down to PositionManagementService.
 */
public record SignalPayload(
  SignalType signal,
  double price,
  Instant timestamp,
  long instrumentId,
  String symbol,
  String displaySymbol,
  double confidence,
  String reason,
  String reasonDesc,
  double niftyPrice,
  boolean isContinuity
) {
}
