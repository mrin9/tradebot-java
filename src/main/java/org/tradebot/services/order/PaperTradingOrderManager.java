package org.tradebot.services.order;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.jboss.logging.Logger;

/**
 * Simulates order placement by logging them in-memory.
 * Used for Backtesting. Orders always fill instantly at the given price.
 * Mirrors Python's PaperTradingOrderManager.
 *
 * Not a CDI bean — instantiated directly.
 */
public class PaperTradingOrderManager implements OrderManager {

  private static final Logger LOG = Logger.getLogger(PaperTradingOrderManager.class);

  private final Map<String, OrderResult> orders = new ConcurrentHashMap<>();
  private final AtomicInteger orderCounter = new AtomicInteger(1);

  @Override
  public OrderResult placeOrder(String symbol, String side, int quantity, String orderType, double price, Instant timestamp) {
    String orderId = "PAPER-" + orderCounter.getAndIncrement();
    Instant ts = timestamp != null ? timestamp : Instant.now();

    OrderResult order = new OrderResult(orderId, symbol, side, quantity, "FILLED", price, ts);
    orders.put(orderId, order);

    LOG.debugf("[PAPER TRADE] Placing Order: %s %d %s @ %s | ID: %s", side, quantity, symbol, orderType, orderId);
    return order;
  }

  @Override
  public boolean cancelOrder(String orderId) {
    if (orders.containsKey(orderId)) {
      OrderResult old = orders.get(orderId);
      orders.put(orderId, new OrderResult(old.orderId(), old.symbol(), old.side(), old.quantity(), "CANCELLED", old.price(), old.timestamp()));
      LOG.infof("[PAPER TRADE] Order %s Cancelled.", orderId);
      return true;
    }
    return false;
  }

  @Override
  public OrderResult getOrderStatus(String orderId) {
    OrderResult order = orders.get(orderId);
    if (order == null) {
      return new OrderResult(orderId, "", "", 0, "UNKNOWN", 0, Instant.now());
    }
    return order;
  }
}
