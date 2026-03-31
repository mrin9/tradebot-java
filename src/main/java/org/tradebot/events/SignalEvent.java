package org.tradebot.events;

import org.tradebot.models.SignalPayload;

/**
 * Event fired by StrategyExecutionService when a trading signal is generated.
 * Observed by PositionManagementService to execute entries or exits.
 */
public record SignalEvent(SignalPayload payload) {

  @Override
  public String toString() {
    return "SignalEvent{"
      + "payload=" + payload
      + '}';
  }
}
