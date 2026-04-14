package org.tradebot.services.order;

import java.time.Instant;

/**
 * Abstract interface for Order Management.
 * Mirrors Python's OrderManager ABC.
 *
 * Implementations:
 * - PaperTradingOrderManager: Simple in-memory, instant-fill (backtesting)
 * - MockOrderManager: XTS API simulator with MongoDB persistence (paper trading)
 * - XtsOrderManager: Real XTS Interactive API (live trading)
 */
public interface OrderManager {

  /**
   * Places an order. Returns an OrderResult with at least: orderId, status, price, quantity.
   *
   * @param symbol    Exchange instrument ID (as string)
   * @param side      "BUY" or "SELL"
   * @param quantity  Number of lots
   * @param orderType "MARKET" or "LIMIT"
   * @param price     Limit price (0 for market orders)
   * @param timestamp Order placement time
   * @return OrderResult with fill details
   */
  OrderResult placeOrder(String symbol, String side, int quantity, String orderType, double price, Instant timestamp);

  /**
   * Cancels a previously placed order.
   *
   * @param orderId The order ID to cancel
   * @return true if cancellation was successful
   */
  boolean cancelOrder(String orderId);

  /**
   * Queries the current status of an order.
   * Returns OrderResult with at least: status, price, quantity.
   *
   * @param orderId The order ID to query
   * @return OrderResult with current status
   */
  OrderResult getOrderStatus(String orderId);
}
