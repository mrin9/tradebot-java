package org.tradebot.services.order;

import com.mongodb.client.MongoCollection;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Random;
import java.util.function.BiFunction;
import org.bson.Document;
import org.jboss.logging.Logger;

/**
 * Order manager that persists orders to MongoDB (mock_api collection)
 * using the exact XTS API response structure.
 * Mirrors Python's MockOrderManager.
 *
 * place_order returns only AppOrderID (like real XTS).
 * Order state trail is stored as an array matching the get_order_history API response.
 *
 * Not a CDI bean — instantiated directly with required dependencies.
 */
public class MockOrderManager implements OrderManager {

  private static final Logger LOG = Logger.getLogger(MockOrderManager.class);
  private static final String MOCK_API_COLLECTION = "mock_api";
  private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("dd-MMM-yyyy HH:mm:ss");
  private static final Random RANDOM = new Random();

  private final String clientId;
  private final String exchangeSegment;
  private final MongoCollection<Document> collection;
  private final boolean simulateMarginRejection;
  private final double availableMargin;
  private final int lotSize;

  /**
   * Optional: callback to fetch a live quote for realistic papertrade fills.
   * BiFunction<Integer(segment), Integer(instrumentId)> -> Double (LTP) or null.
   */
  private final BiFunction<Integer, Integer, Double> fetchQuoteFn;

  private String sessionId;
  private double usedMargin = 0.0;

  public MockOrderManager(
    MongoCollection<Document> collection,
    String clientId,
    String exchangeSegment,
    boolean simulateMarginRejection,
    double availableMargin,
    int lotSize,
    BiFunction<Integer, Integer, Double> fetchQuoteFn
  ) {
    this.collection = collection;
    this.clientId = clientId;
    this.exchangeSegment = exchangeSegment;
    this.simulateMarginRejection = simulateMarginRejection;
    this.availableMargin = availableMargin;
    this.lotSize = lotSize;
    this.fetchQuoteFn = fetchQuoteFn;
  }

  public void setSessionId(String sessionId) {
    this.sessionId = sessionId;
  }

  @Override
  public OrderResult placeOrder(String symbol, String side, int quantity, String orderType, double price, Instant timestamp) {
    Instant now = timestamp != null ? timestamp : Instant.now();
    long appOrderId = generateAppOrderId();
    String timeStr = TIME_FMT.format(now.atZone(ZoneId.of("Asia/Kolkata")));
    double tradedPrice = price;

    // If a live quote fetcher is available (Papertrade), fire it to get the TRUE LTP
    if (fetchQuoteFn != null) {
      LOG.infof("[MOCK API] ⚡ Firing Live Quote for %s to simulate real execution price...", symbol);
      try {
        int segment = "NSEFO".equals(exchangeSegment) ? 2 : 1;
        Double ltp = fetchQuoteFn.apply(segment, Integer.parseInt(symbol));
        if (ltp != null && ltp > 0) {
          tradedPrice = ltp;
          LOG.infof("[MOCK API] ✅ Extracted Live LTP for Mock Execution: %.2f", tradedPrice);
        }
      } catch (Exception e) {
        LOG.warnf("[MOCK API] ⚠️ Failed to fetch Live Quote for %s, using fallback price %.2f: %s", symbol, price, e.getMessage());
      }
    }

    LOG.infof("[MOCK API] place_order(symbol=%s, side=%s, qty=%d, type=%s, price=%.2f, time=%s)",
      symbol, side, quantity, orderType, tradedPrice, timeStr);

    // Build state trail: always starts with "New"
    Document newEntry = buildOrderEntry(appOrderId, symbol, side, quantity, orderType, price, timeStr, "New", 0, 0, quantity, "");

    // Determine final state
    Document finalEntry;
    if ("BUY".equals(side) && !checkMargin(tradedPrice, quantity)) {
      finalEntry = buildOrderEntry(appOrderId, symbol, side, quantity, orderType, price, timeStr, "Rejected", 0, 0, quantity, "Insufficient margin");
    } else {
      finalEntry = buildOrderEntry(appOrderId, symbol, side, quantity, orderType, price, timeStr, "Filled", tradedPrice, quantity, 0, "");
      // Track margin
      double marginDelta = tradedPrice * quantity * lotSize;
      if ("BUY".equals(side)) {
        usedMargin += marginDelta;
      } else {
        usedMargin = Math.max(0, usedMargin - marginDelta);
      }
    }

    // Store in MongoDB as XTS order_history structure
    Document doc = new Document()
      .append("AppOrderID", appOrderId)
      .append("symbol", symbol)
      .append("sessionId", sessionId)
      .append("result", List.of(newEntry, finalEntry));
    collection.insertOne(doc);

    // Log XTS-style place_order response
    LOG.infof("[MOCK API] Response: {type: \"success\", result: {AppOrderID: %d}}", appOrderId);

    return new OrderResult(
      String.valueOf(appOrderId), symbol, side, quantity, "PENDING", tradedPrice, now
    );
  }

  @Override
  public boolean cancelOrder(String orderId) {
    Document doc = collection.find(new Document("AppOrderID", Long.parseLong(orderId))).first();
    if (doc == null) {
      return false;
    }
    String timeStr = TIME_FMT.format(Instant.now().atZone(ZoneId.of("Asia/Kolkata")));
    // Add cancelled entry to the trail
    collection.updateOne(
      new Document("AppOrderID", Long.parseLong(orderId)),
      new Document("$push", new Document("result",
        new Document("OrderStatus", "Cancelled").append("LastUpdateDateTime", timeStr)))
    );
    LOG.infof("[MOCK API] cancel_order(appOrderID=%s) → Cancelled", orderId);
    return true;
  }

  @Override
  public OrderResult getOrderStatus(String orderId) {
    LOG.infof("[MOCK API] get_order_history(appOrderID=%s)", orderId);
    Document doc = collection.find(new Document("AppOrderID", Long.parseLong(orderId))).first();
    if (doc == null) {
      return new OrderResult(orderId, "", "", 0, "UNKNOWN", 0, Instant.now());
    }

    @SuppressWarnings("unchecked")
    List<Document> trail = (List<Document>) doc.get("result");
    if (trail == null || trail.isEmpty()) {
      return new OrderResult(orderId, "", "", 0, "UNKNOWN", 0, Instant.now());
    }

    // Parse last element of the state trail — this is the current/final state
    Document finalEntry = trail.getLast();
    String rawStatus = finalEntry.getString("OrderStatus");
    String status = "Filled".equals(rawStatus) ? "FILLED" : rawStatus.toUpperCase();

    double filledPrice = finalEntry.getDouble("OrderAverageTradedPrice") != null
      ? finalEntry.getDouble("OrderAverageTradedPrice") : 0.0;
    int cumQty = finalEntry.getInteger("CumulativeQuantity") != null
      ? finalEntry.getInteger("CumulativeQuantity") : 0;

    LOG.infof("[MOCK API] Response: Final Status: %s, AvgPrice: %.2f, CumQty: %d", rawStatus, filledPrice, cumQty);

    return new OrderResult(orderId, doc.getString("symbol"), "", cumQty, status, filledPrice, Instant.now());
  }

  // --- Private Helpers ---

  private long generateAppOrderId() {
    return 1_000_000_000L + RANDOM.nextLong(9_000_000_000L);
  }

  private boolean checkMargin(double price, int quantity) {
    if (!simulateMarginRejection) {
      return true;
    }
    double required = price * quantity * lotSize;
    double available = availableMargin - usedMargin;
    if (required > available) {
      LOG.warnf("[MOCK ORDER] ❌ MARGIN REJECTED | Required: ₹%,.2f | Available: ₹%,.2f", required, available);
      return false;
    }
    return true;
  }

  private Document buildOrderEntry(long appOrderId, String symbol, String side, int quantity,
    String orderType, double price, String timeStr, String status,
    double tradedPrice, int cumQty, int leavesQty, String rejectReason) {
    return new Document()
      .append("LoginID", clientId)
      .append("ClientID", clientId)
      .append("AppOrderID", appOrderId)
      .append("ExchangeOrderID", String.valueOf(1_000_000_000_000L + RANDOM.nextLong(9_000_000_000_000L)))
      .append("ExchangeSegment", exchangeSegment)
      .append("ExchangeInstrumentID", parseIntSafe(symbol))
      .append("OrderSide", side)
      .append("OrderType", orderType)
      .append("ProductType", "NRML")
      .append("TimeInForce", "DAY")
      .append("OrderPrice", "Limit".equalsIgnoreCase(orderType) ? price : 0)
      .append("OrderQuantity", quantity)
      .append("OrderStatus", status)
      .append("OrderAverageTradedPrice", tradedPrice)
      .append("LeavesQuantity", leavesQty)
      .append("CumulativeQuantity", cumQty)
      .append("OrderGeneratedDateTime", timeStr)
      .append("ExchangeTransactTime", timeStr)
      .append("LastUpdateDateTime", timeStr)
      .append("CancelRejectReason", rejectReason)
      .append("OrderUniqueIdentifier", "MOCK-" + appOrderId)
      .append("MessageCode", 9004);
  }

  private int parseIntSafe(String s) {
    try {
      return Integer.parseInt(s);
    } catch (NumberFormatException e) {
      return 0;
    }
  }
}
