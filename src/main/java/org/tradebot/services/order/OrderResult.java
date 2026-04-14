package org.tradebot.services.order;

import java.time.Instant;

/**
 * Normalized order result returned by all OrderManager implementations.
 * Maps to Python's dict with: order_id, symbol, side, quantity, status, price, timestamp.
 */
public record OrderResult(
  String orderId,
  String symbol,
  String side,
  int quantity,
  String status,
  double price,
  Instant timestamp
) {
}
