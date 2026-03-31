package org.tradebot.services;

import io.socket.client.IO;
import io.socket.client.Socket;
import io.socket.emitter.Emitter;
import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.net.URI;
import java.time.Instant;
import java.time.LocalTime;
import java.util.List;
import org.jboss.logging.Logger;
import org.tradebot.core.config.MarketConstants;
import org.tradebot.models.Candle;
import org.tradebot.utils.TradeFormatter;
import org.tradebot.xts.XtsApi;
import org.tradebot.xts.XtsNormalizer;
import org.tradebot.xts.XtsSessionManager;

@ApplicationScoped
public class XtsMarketDataSocketClient {

  private static final Logger LOG = Logger.getLogger(XtsMarketDataSocketClient.class);

  @Inject
  XtsSessionManager sessionManager;

  @Inject
  DataIngestionService ingestionService;
  @Inject
  MarketConstants constants;

  // Removed auto-start @Observes StartupEvent to prevent socket connection in
  // Backtest mode.
  // Live mode explicitly calls connect() via CommandLineRunner.
  private Socket socket;

  public void connect() {
    try {
      XtsApi client = sessionManager.getMarketClient();
      String token = client.getToken();
      String userId = client.getUserId();
      String baseUrl = client.getBaseUrl();

      String publishFormat = "JSON";
      String broadcastMode = "Full";

      String connectionUrl = String.format("%s/?token=%s&userID=%s&publishFormat=%s&broadcastMode=%s",
        baseUrl, token, userId, publishFormat, broadcastMode);

      IO.Options options = new IO.Options();
      options.path = "/apimarketdata/socket.io";
      options.reconnection = true;
      options.transports = new String[]{"websocket"};

      socket = IO.socket(URI.create(connectionUrl), options);

      socket.on(Socket.EVENT_CONNECT,
        args -> LOG.info(TradeFormatter.formatConnection("CONNECTED",
          "Market Data Socket connected successfully!")))
        .on(Socket.EVENT_DISCONNECT,
          args -> LOG.info(TradeFormatter.formatConnection("DISCONNECTED",
            "Market Data Socket disconnected!")))
        .on(Socket.EVENT_CONNECT_ERROR, args -> {
          if (args.length > 0 && args[0] instanceof Throwable) {
            LOG.info(TradeFormatter.formatConnection("ERROR",
              "Market Data Socket connect error: " + args[0]));
          } else {
            LOG.info(TradeFormatter.formatConnection("ERROR",
              "Market Data Socket connect error"));
          }
        })
        .on("1501-json-full", new MarketDataListener("1501"))
        .on("1505-json-full", new MarketDataListener("1505"))
        .on("1512-json-full", new MarketDataListener("1512"));

      socket.connect();
    } catch (Exception e) {
      LOG.error("Failed to initialize Socket.IO client", e);
    }
  }

  public void disconnect() {
    if (socket != null && socket.connected()) {
      socket.disconnect();
    }
  }

  public void debugConnect(String printMode) {
    try {
      XtsApi client = sessionManager.getMarketClient();
      String token = client.getToken();
      String userId = client.getUserId();
      String baseUrl = client.getBaseUrl();

      String connectionUrl = String.format("%s/?token=%s&userID=%s&publishFormat=JSON&broadcastMode=Full",
        baseUrl, token, userId);

      IO.Options options = new IO.Options();
      options.path = "/apimarketdata/socket.io";
      options.reconnection = true;
      options.transports = new String[]{"websocket"};

      socket = IO.socket(URI.create(connectionUrl), options);

      socket.on(Socket.EVENT_CONNECT, args -> {
        LOG.info("🟢 Socket Debugger Protected: CONNECTED");
        subscribeTestInstruments();
      })
        .on(Socket.EVENT_DISCONNECT, args -> LOG.info("🔴 Socket Debugger: DISCONNECTED"))
        .on("1501-json-full", new DebugMarketDataListener("1501", printMode))
        .on("1502-json-full", new DebugMarketDataListener("1502", printMode))
        .on("1505-json-full", new DebugMarketDataListener("1505", printMode))
        .on("1512-json-full", new DebugMarketDataListener("1512", printMode));

      socket.connect();
    } catch (Exception e) {
      LOG.error("Failed to initialize Debug Socket client", e);
    }
  }

  public void subscribe(List<Long> instrumentIds) {
    if (instrumentIds == null || instrumentIds.isEmpty()) {
      return;
    }

    JsonArray instruments = new JsonArray();
    for (Long instrumentId : instrumentIds) {
      instruments.add(new JsonObject()
        .put("exchangeSegment", instrumentId == constants.getNiftyInstrumentId() ? constants.getNiftyExchangeSegment() : 2)
        .put("exchangeInstrumentID", instrumentId));
    }

    LOG.infof("📡 Subscribing to %d instruments...", instrumentIds.size());
    try {
      sessionManager.getMarketClient().subscribe(instruments);
    } catch (Exception e) {
      LOG.error("Failed to subscribe to instruments", e);
    }
  }

  private void subscribeTestInstruments() {
    JsonArray instruments = new JsonArray()
      .add(new JsonObject().put("exchangeSegment", constants.getNiftyExchangeSegment())
        .put("exchangeInstrumentID", constants.getNiftyInstrumentId()))// NIFTY
      .add(new JsonObject().put("exchangeSegment", constants.getNiftyExchangeSegment())
        .put("exchangeInstrumentID", constants.getNiftyInstrumentId() + 9)); // NIFTY IT (using Nifty +
    // 9 as a guess or constant
    // if defined)

    LOG.info("📡 Subscribing to test instruments: " + instruments.encode());
    sessionManager.getMarketClient().subscribe(instruments);
  }

  public void processEvent(String code, Object... args) {
    try {
      if (args.length == 0 || args[0] == null) {
        return;
      }

      JsonObject normalized = XtsNormalizer.normalizeXtsEvent(code, args[0]);
      if (normalized == null) {
        return;
      }

      Candle tick = new Candle();
      tick.setInstrumentId(normalized.getLong("i"));

      String isoDateTime = normalized.getString("isoDt");
      if (isoDateTime != null) {
        tick.setTimestamp(Instant.parse(isoDateTime));
      } else {
        tick.setTimestamp(Instant.now());
      }

      if ("1505".equals(code)) {
        tick.setOpen(normalized.getDouble("o", 0.0));
        tick.setHigh(normalized.getDouble("h", 0.0));
        tick.setLow(normalized.getDouble("l", 0.0));
        tick.setClose(normalized.getDouble("c", 0.0));
      } else {
        Double lastTradedPrice = normalized.getDouble("p");
        if (lastTradedPrice == null) {
          lastTradedPrice = normalized.getDouble("ltp", 0.0);
        }
        tick.setOpen(lastTradedPrice);
        tick.setHigh(lastTradedPrice);
        tick.setLow(lastTradedPrice);
        tick.setClose(lastTradedPrice);
      }

      ingestionService.processRawTick(tick, false, true);

    } catch (Exception e) {
      LOG.error("Error processing socket event " + code, e);
    }
  }

  private static class DebugMarketDataListener implements Emitter.Listener {
    private final String code;
    private final String printMode;
    private long count;

    public DebugMarketDataListener(String code, String printMode) {
      this.code = code;
      this.printMode = printMode;
    }

    @Override
    public void call(Object... args) {
      count++;
      if ("none".equals(printMode)) {
        return;
      }

      if ("reduced".equals(printMode) && count % 100 != 0) {
        return;
      }

      String now = LocalTime.now().toString();
      LOG.infof("[%s] RAW MESSAGE %s (Event #%d): %s", now, code, count, args[0].toString());
    }
  }

  private class MarketDataListener implements Emitter.Listener {
    private final String code;

    public MarketDataListener(String code) {
      this.code = code;
    }

    @Override
    public void call(Object... args) {
      processEvent(code, args);
    }
  }
}
