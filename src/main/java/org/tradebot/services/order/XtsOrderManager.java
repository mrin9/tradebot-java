package org.tradebot.services.order;

import io.vertx.core.json.JsonObject;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import org.jboss.logging.Logger;
import org.tradebot.xts.XtsApi;

/**
 * Executes actual orders via the XTS Interactive API.
 * Mirrors Python's XTSOrderManager.
 *
 * Not a CDI bean — instantiated directly with the XtsApi client.
 */
public class XtsOrderManager implements OrderManager {

  private static final Logger LOG = Logger.getLogger(XtsOrderManager.class);
  private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("dd-MMM-yyyy HH:mm:ss");

  private final XtsApi interactiveClient;
  private final String exchangeSegment;

  private String sessionId;

  public XtsOrderManager(XtsApi interactiveClient, String exchangeSegment) {
    this.interactiveClient = interactiveClient;
    this.exchangeSegment = exchangeSegment;
  }

  public void setSessionId(String sessionId) {
    this.sessionId = sessionId;
  }

  @Override
  public OrderResult placeOrder(String symbol, String side, int quantity, String orderType, double price, Instant timestamp) {
    Instant now = timestamp != null ? timestamp : Instant.now();
    String timeStr = TIME_FMT.format(now.atZone(ZoneId.of("Asia/Kolkata")));

    LOG.infof("[LIVE API] place_order(symbol=%s, side=%s, qty=%d, type=%s, limit_price=%.2f, time=%s)",
      symbol, side, quantity, orderType, price, timeStr);

    try {
      // Map to XTS conventions (case-sensitive)
      String xtsOrderType = "MARKET".equalsIgnoreCase(orderType) ? "Market" : capitalize(orderType);
      String xtsSide = "BUY".equalsIgnoreCase(side) ? "Buy" : "Sell";
      double limitPrice = "Market".equals(xtsOrderType) ? 0 : price;

      JsonObject response = interactiveClient.placeOrder(
        exchangeSegment, Integer.parseInt(symbol), xtsSide, xtsOrderType,
        quantity, limitPrice, "LIVE-TRADE"
      );

      if (response != null && "success".equals(response.getString("type"))) {
        JsonObject result = response.getJsonObject("result");
        long appOrderId = result.getLong("AppOrderID");
        LOG.infof("[LIVE API] Order successfully placed. AppOrderID: %d", appOrderId);
        return new OrderResult(String.valueOf(appOrderId), symbol, side, quantity, "PENDING", price, now);
      } else {
        String desc = response != null ? response.getString("description", "Unknown error") : "Null response";
        LOG.errorf("[LIVE API] Failed to place order. Response: %s", desc);
        return new OrderResult("", symbol, side, quantity, "REJECTED", price, now);
      }
    } catch (Exception e) {
      LOG.errorf("[LIVE API] Exception placing order: %s", e.getMessage());
      return new OrderResult("", symbol, side, quantity, "REJECTED", price, now);
    }
  }

  @Override
  public boolean cancelOrder(String orderId) {
    try {
      JsonObject response = interactiveClient.cancelOrder(Integer.parseInt(orderId), "LIVE-TRADE-CANCEL");
      if (response != null && "success".equals(response.getString("type"))) {
        LOG.infof("[LIVE API] cancel_order(appOrderID=%s) → Success", orderId);
        return true;
      }
      LOG.warnf("[LIVE API] Cancel order failed. Response: %s", response);
      return false;
    } catch (Exception e) {
      LOG.errorf("[LIVE API] Exception cancelling order %s: %s", orderId, e.getMessage());
      return false;
    }
  }

  @Override
  public OrderResult getOrderStatus(String orderId) {
    LOG.infof("[LIVE API] get_order_history(appOrderID=%s)", orderId);
    if (orderId == null || orderId.isBlank()) {
      return new OrderResult(orderId, "", "", 0, "UNKNOWN", 0, Instant.now());
    }

    try {
      JsonObject response = interactiveClient.getOrderHistory(Integer.parseInt(orderId));

      if (response == null || !"success".equals(response.getString("type"))) {
        LOG.errorf("[LIVE API] Failed to fetch order history for %s: %s", orderId, response);
        return new OrderResult(orderId, "", "", 0, "UNKNOWN", 0, Instant.now());
      }

      // The result is an array of order state entries — take the last one
      var trail = response.getJsonArray("result");
      if (trail == null || trail.isEmpty()) {
        return new OrderResult(orderId, "", "", 0, "UNKNOWN", 0, Instant.now());
      }

      JsonObject finalEntry = trail.getJsonObject(trail.size() - 1);
      String rawStatus = finalEntry.getString("OrderStatus", "Unknown");
      String status = "Filled".equals(rawStatus) ? "FILLED" : rawStatus.toUpperCase();

      double filledPrice = finalEntry.getDouble("OrderAverageTradedPrice") != null
        ? finalEntry.getDouble("OrderAverageTradedPrice") : 0.0;
      int cumQty = finalEntry.getInteger("CumulativeQuantity") != null
        ? finalEntry.getInteger("CumulativeQuantity") : 0;

      LOG.infof("[LIVE API] Response parsed. Final Status: %s, AvgPrice: %.2f, CumQty: %d", rawStatus, filledPrice, cumQty);

      return new OrderResult(orderId, "", "", cumQty, status, filledPrice, Instant.now());

    } catch (Exception e) {
      LOG.errorf("[LIVE API] Exception fetching order status for %s: %s", orderId, e.getMessage());
      return new OrderResult(orderId, "", "", 0, "UNKNOWN", 0, Instant.now());
    }
  }

  private String capitalize(String s) {
    if (s == null || s.isEmpty()) return s;
    return s.substring(0, 1).toUpperCase() + s.substring(1).toLowerCase();
  }
}
