package org.tradebot.services;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.jboss.logging.Logger;
import org.tradebot.core.config.MarketConstants;
import org.tradebot.core.config.TradeConfig;
import org.tradebot.events.IndicatorsUpdatedEvent;
import org.tradebot.events.SignalEvent;
import org.tradebot.models.Candle;
import org.tradebot.models.Instrument;
import org.tradebot.models.Position;
import org.tradebot.models.SignalPayload;
import org.tradebot.models.StrategyConfig;
import org.tradebot.models.enums.SignalType;
import org.tradebot.strategies.StrategyRegistry;
import org.tradebot.strategies.TradingStrategy;
import org.tradebot.utils.TradeFormatter;

/**
 * Orchestrates technical indicators and invokes the dynamically loaded Strategy Logic.
 */
@ApplicationScoped
public class StrategyService {

  private static final Logger LOG = Logger.getLogger(StrategyService.class);
  private final Map<Long, Map<String, Object>> indicatorCache = new ConcurrentHashMap<>();
  @Inject
  Event<SignalEvent> signalPublisher;
  @Inject
  PositionManager positionManager;
  @Inject
  StrategyRegistry strategyRegistry;
  @Inject
  MarketConstants constants;
  @Inject
  ContractDiscoveryService discoveryService;
  @Inject
  TradeConfig config;
  private String symbol;
  private String series;
  private LocalDate sessionDate;
  private String currentStrategyId;
  private TradingStrategy strategy;
  private StrategyConfig currentConfig;
  private boolean isBacktestMode;
  private long spotInstrumentId;

  public void setSessionEnv(String symbol, String series, LocalDate sessionDate) {
    this.symbol = symbol;
    this.series = series;
    this.sessionDate = sessionDate;
  }

  public void setBacktestMode(boolean mode) {
    this.isBacktestMode = mode;
  }

  public void setConfig(StrategyConfig config) {
    this.currentConfig = config;
  }

  public void setSpotInstrumentId(long id) {
    this.spotInstrumentId = id;
  }

  public void setStrategy(String strategyId) {
    this.currentStrategyId = strategyId;
    this.strategy = strategyRegistry.get(strategyId);
    if (this.strategy == null) {
      LOG.errorf("Strategy ID '%s' not found in registry!", strategyId);
    } else {
      LOG.infof("Strategy execution switched to: %s", strategy.getClass().getSimpleName());
    }
  }

  public void onIndicatorsUpdated(@Observes IndicatorsUpdatedEvent event) {
    long instrumentId = event.instrumentId();
    indicatorCache.put(instrumentId, event.latestIndicators());

    // Heartbeat on Spot (Only if not warming up)
    if (instrumentId == spotInstrumentId && !event.warmupPhase()) {
      SessionSnapshot snap = buildSnapshot(event.timestamp());
      if (snap != null) {
        logHeartbeat(snap, event.timestamp());
        if (strategy != null) {
          evaluateStrategy(snap, event.timestamp());
        }
      }
    }
  }

  private SessionSnapshot buildSnapshot(Instant timestamp) {
    Map<String, Object> spotInds = indicatorCache.getOrDefault(spotInstrumentId, new HashMap<>());
    Double price = getPriceFromInds(spotInds);
    if (price == null) {
      return null;
    }

    int step = constants.getNiftyStrikeStep();
    double atmStrike = discoveryService.getAtmStrike(price, step);
    
    String selectionTask = config.getStrikeSelection(); // e.g. ATM, OTM-1, ITM-2
    double ceStrike = atmStrike;
    double peStrike = atmStrike;

    if (selectionTask != null && !selectionTask.equalsIgnoreCase("ATM")) {
      try {
        String[] parts = selectionTask.split("-");
        String type = parts[0].toUpperCase();
        int offset = parts.length > 1 ? Integer.parseInt(parts[1]) : 0;

        if (type.equals("OTM")) {
          ceStrike = atmStrike + (offset * step);
          peStrike = atmStrike - (offset * step);
        } else if (type.equals("ITM")) {
          ceStrike = atmStrike - (offset * step);
          peStrike = atmStrike + (offset * step);
        }
      } catch (Exception e) {
        LOG.warnf("Failed to parse strike selection: %s, falling back to ATM", selectionTask);
      }
    }

    // Extract current time for expiry jump awareness
    LocalTime currentTime = timestamp.atZone(ZoneId.of(constants.getTimezone())).toLocalTime();

    Instrument ceInst = discoveryService.resolveOptionContractWithFallback(ceStrike, true, symbol, series, sessionDate, atmStrike, currentTime);
    Instrument peInst = discoveryService.resolveOptionContractWithFallback(peStrike, false, symbol, series, sessionDate, atmStrike, currentTime);
    
    Map<String, Object> unifiedMap = buildMappedIndicators(ceInst, peInst);
    return new SessionSnapshot(price, atmStrike, ceInst, peInst, unifiedMap);
  }

  private void logHeartbeat(SessionSnapshot snap, Instant timestamp) {
    if (isBacktestMode && !config.isVerbose()) {
      return;
    }

    int interval = currentConfig != null ? currentConfig.timeframeSeconds() : 180;
    String timeDisplay = TradeFormatter.formatTimeRange(timestamp, interval);

    Position pos = positionManager.getCurrentPosition();
    String tradeDesc = pos != null ? (pos.getDisplaySymbol() != null ? pos.getDisplaySymbol() : String.valueOf(pos.getInstrumentId())) : "None";
    boolean isLong = pos == null || pos.getIntent() == SignalType.LONG;
    String ceSymbol = snap.ce() != null ? snap.ce().getSymbol() : "CE";
    String peSymbol = snap.pe() != null ? snap.pe().getSymbol() : "PE";
    String activeDesc = isLong ? ceSymbol : peSymbol;
    String inverseDesc = isLong ? peSymbol : ceSymbol;

    LOG.info(TradeFormatter.formatHeartbeat(
      timeDisplay, "SPOT", snap.unifiedMap(), tradeDesc, activeDesc, inverseDesc
    ));
  }

  private Double getPriceFromInds(Map<String, Object> inds) {
    Object p = inds.get("price");
    if (p == null) {
      p = inds.get("nifty-price");
    }
    return p instanceof Number ? ((Number) p).doubleValue() : null;
  }

  private void evaluateStrategy(SessionSnapshot snap, Instant timestamp) {
    Map<String, Double> indicatorDoubles = new HashMap<>();
    for (Map.Entry<String, Object> entry : snap.unifiedMap().entrySet()) {
      if (entry.getValue() instanceof Number) {
        indicatorDoubles.put(entry.getKey(), ((Number) entry.getValue()).doubleValue());
      } else if (entry.getValue() instanceof Boolean) {
        indicatorDoubles.put(entry.getKey(), (Boolean) entry.getValue() ? 1.0 : 0.0);
      }
    }

    Position pos = positionManager.getCurrentPosition();
    int interval = currentConfig != null ? currentConfig.timeframeSeconds() : 180;
    Instant signalTime = (timestamp != null ? timestamp : Instant.now()).plusSeconds(interval);

    String ceSymbol = snap.ce() != null ? snap.ce().getSymbol() : "CE";
    String peSymbol = snap.pe() != null ? snap.pe().getSymbol() : "PE";
    boolean isCurrentLong = pos == null || pos.getIntent() == SignalType.LONG;
    String activeDesc = isCurrentLong ? ceSymbol : peSymbol;
    String inverseDesc = isCurrentLong ? peSymbol : ceSymbol;

    Candle latestCandle = new Candle();
    latestCandle.setTimestamp(timestamp);
    latestCandle.setClose(snap.price());

    if (pos == null) {
      SignalType signal = strategy.shouldEnter(latestCandle, indicatorDoubles);
      if (signal != null && signal != SignalType.NEUTRAL) {
        boolean isCont = signal == SignalType.LONG_CONT || signal == SignalType.SHORT_CONT;
        SignalType baseSignal = isCont ? (signal == SignalType.LONG_CONT ? SignalType.LONG : SignalType.SHORT) : signal;

        Instrument targetInst = baseSignal == SignalType.LONG ? snap.ce() : snap.pe();
        long targetId = targetInst != null ? targetInst.getId() : spotInstrumentId;
        String targetSymbolString = targetInst != null ? String.valueOf(targetInst.getId()) : String.valueOf(spotInstrumentId);
        String targetDisplaySymbol = targetInst != null ? targetInst.getSymbol() : "NIFTY";

        Double optPrice = indicatorDoubles.get(baseSignal == SignalType.LONG ? "ce-price" : "pe-price");
        double entryPrice = optPrice != null ? optPrice : snap.price();

        SignalPayload payload = new SignalPayload(
          baseSignal, entryPrice, signalTime, targetId, targetSymbolString, targetDisplaySymbol,
          1.0, currentStrategyId + " Entry", "", snap.price(), isCont
        );

        LOG.info(TradeFormatter.formatSignal(
          baseSignal.name(), payload.reason(), payload.timestamp(), interval, snap.unifiedMap(), isCont, activeDesc, inverseDesc
        ));

        signalPublisher.fire(new SignalEvent(payload));
      }
    } else {
      if (strategy.shouldExit(pos, latestCandle, indicatorDoubles)) {
        Double optExitPrice = indicatorDoubles.get("active-price");
        if (optExitPrice == null) {
          optExitPrice = indicatorDoubles.get(pos.getIntent() == SignalType.LONG ? "ce-price" : "pe-price");
        }
        double exitPrice = optExitPrice != null ? optExitPrice : snap.price();

        SignalPayload payload = new SignalPayload(
          SignalType.EXIT, exitPrice, signalTime, pos.getInstrumentId(),
          String.valueOf(pos.getInstrumentId()),
          pos.getIntent() == SignalType.LONG ? ceSymbol : peSymbol,
          1.0, currentStrategyId + " Exit Signal", "", snap.price(), false
        );

        LOG.info(TradeFormatter.formatSignal(
          "EXIT", payload.reason(), payload.timestamp(), interval, snap.unifiedMap(), false, activeDesc, inverseDesc
        ));

        signalPublisher.fire(new SignalEvent(payload));
      }
    }
  }

  public Map<String, Object> buildMappedIndicators(Instrument ceInst, Instrument peInst) {
    Map<String, Object> mapped = new HashMap<>();

    // 1. Map Spot
    Map<String, Object> spotInds = indicatorCache.getOrDefault(spotInstrumentId, new HashMap<>());
    for (Map.Entry<String, Object> entry : spotInds.entrySet()) {
      String key = entry.getKey();
      if (key.startsWith("meta-")) {
        mapped.put(key, entry.getValue());
      } else {
        String prefix = "nifty-";
        String finalKey = key.startsWith(prefix) ? key : prefix + key;
        mapped.put(finalKey, entry.getValue());
        mapped.put(key, entry.getValue());
      }
    }

    // 2. Map CE and PE
    Map<String, Object> ceInds = ceInst != null ? indicatorCache.getOrDefault(ceInst.getId(), new HashMap<>()) : new HashMap<>();
    Map<String, Object> peInds = peInst != null ? indicatorCache.getOrDefault(peInst.getId(), new HashMap<>()) : new HashMap<>();

    applyInstrumentMapping(mapped, ceInds, "ce-");
    applyInstrumentMapping(mapped, peInds, "pe-");

    // 3. Map Active/Inverse/Trade
    Position pos = positionManager.getCurrentPosition();
    boolean isLong = pos == null || pos.getIntent() == SignalType.LONG;

    // active- and inverse- ALWAYS follow the current ATM contracts
    Map<String, Object> activeSource = isLong ? ceInds : peInds;
    Map<String, Object> inverseSource = isLong ? peInds : ceInds;

    applyInstrumentMapping(mapped, activeSource, "active-");
    applyInstrumentMapping(mapped, inverseSource, "inverse-");

    // trade- ALWAYS follows the instrument currently being traded (pinned)
    if (pos != null) {
      long tradedId = pos.getInstrumentId();
      Map<String, Object> tradeSource = indicatorCache.getOrDefault(tradedId, new HashMap<>());
      applyInstrumentMapping(mapped, tradeSource, "trade-");
    }

    return mapped;
  }

  private void applyInstrumentMapping(Map<String, Object> target, Map<String, Object> source, String prefix) {
    for (Map.Entry<String, Object> entry : source.entrySet()) {
      String key = entry.getKey();
      if (key.startsWith("meta-")) {
        target.putIfAbsent(key, entry.getValue());
      } else {
        // Avoid double prefixing
        String finalKey = key.startsWith(prefix) ? key : prefix + key;
        target.put(finalKey, entry.getValue());
      }
    }
  }

  /**
   * Captures the resolved ATM instruments and unified indicator map for the current tick.
   * Built once per SPOT tick and shared between logHeartbeat and evaluateStrategy
   * to avoid duplicate ATM resolution.
   */
  private record SessionSnapshot(
    double price,
    double atmStrike,
    Instrument ce,
    Instrument pe,
    Map<String, Object> unifiedMap
  ) {
  }
}
