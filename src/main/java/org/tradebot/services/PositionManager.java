package org.tradebot.services;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import lombok.Getter;
import lombok.Setter;
import org.jboss.logging.Logger;
import org.tradebot.core.config.MarketConstants;
import org.tradebot.core.config.TradeConfig;
import org.tradebot.events.IndicatorsUpdatedEvent;
import org.tradebot.events.MarketTickEvent;
import org.tradebot.events.SignalEvent;
import org.tradebot.models.Candle;
import org.tradebot.models.Position;
import org.tradebot.models.SignalPayload;
import org.tradebot.models.enums.SignalType;
import org.tradebot.repository.TradeRepository;
import org.tradebot.services.order.OrderManager;
import org.tradebot.services.order.OrderResult;
import org.tradebot.utils.TradeFormatter;

@ApplicationScoped
public class PositionManager {

  private static final Logger LOG = Logger.getLogger(PositionManager.class);

  private final Map<Long, Position> activePositions = new ConcurrentHashMap<>();
  @Getter
  private final List<Position> tradesHistory = new ArrayList<>();
  private final Map<Long, Map<String, Object>> latestIndicators = new ConcurrentHashMap<>();
  @Inject
  TradeConfig config;

  @Inject
  MarketConstants constants;

  @Inject
  TradeRepository tradeRepository;

  @Inject
  DiagnosticService diagnosticService;

  @Inject
  IndicatorService indicatorService;
  @Getter
  private double sessionRealizedPnl = 0.0;
  @Getter
  @Setter
  private String sessionId = "session-" + Instant.now().getEpochSecond();
  private double lastNiftyPrice = 0.0;
  private int cycleCounter = 0;
  @Getter
  private int partialTradesCount = 0;
  @Getter
  private int entryCount = 0;
  @Getter
  private int exitCount = 0;
  private boolean isBacktestMode = false;

  @Getter
  @Setter
  private OrderManager orderManager;

  public void setBacktestMode(boolean mode) {
    this.isBacktestMode = mode;
  }

  public void clearStateForTesting() {
    activePositions.clear();
    tradesHistory.clear();
    latestIndicators.clear();
    sessionRealizedPnl = 0.0;
    cycleCounter = 0;
    partialTradesCount = 0;
    entryCount = 0;
    exitCount = 0;
  }

  public Position getActivePosition(long instrumentId) {
    return activePositions.get(instrumentId);
  }

  public Position getCurrentPosition() {
    return activePositions.values().stream().findFirst().orElse(null);
  }

  public List<Long> getActivePositionIds() {
    return new ArrayList<>(activePositions.keySet());
  }

  public void onSignalReceived(@Observes SignalEvent event) {
    SignalPayload payload = event.payload();
    long instrumentId = payload.instrumentId();

    // Guard 1: Trade Start Time — block all signals before market open
    ZonedDateTime signalZdt = payload.timestamp().atZone(ZoneId.of(constants.getTimezone()));
    LocalTime signalTime = signalZdt.toLocalTime();
    LocalTime startTime = LocalTime.parse(config.getTradeStartTime());
    if (signalTime.isBefore(startTime)) {
      return;
    }

    Position currentPosition = activePositions.get(instrumentId);

    // Java 26 Switch Expression
    switch (payload.signal()) {
      case EXIT -> {
        if (currentPosition != null) {
          closePosition(instrumentId, payload.price(), payload.timestamp(), "SIGNAL_EXIT", payload.reason());
        }
      }
      case LONG, SHORT, LONG_CONT, SHORT_CONT -> {
        if (currentPosition != null) {
          if (currentPosition.getIntent() != payload.signal()) {
            // Handle Flip
            closePosition(instrumentId, payload.price(), payload.timestamp(), "SIGNAL_EXIT", "Intent Flip");
            openPosition(instrumentId, payload);
          } else {
            tryPyramidAdd(currentPosition, payload);
          }
        } else {
          openPosition(instrumentId, payload);
        }
      }
      default -> LOG.debugf("Ignored neutral or unknown signal: %s", payload.signal());
    }
  }

  private void openPosition(long instrumentId, SignalPayload payload) {
    // Guard 2: Last Entry Time — block new entries after cutoff
    ZonedDateTime signalZdt = payload.timestamp().atZone(ZoneId.of(constants.getTimezone()));
    LocalTime signalTime = signalZdt.toLocalTime();
    LocalTime lastEntryTime = LocalTime.parse(config.getTradeLastEntryTime());
    if (!signalTime.isBefore(lastEntryTime)) {
      LOG.warnf("🛑 Late Day Block: Attempting to enter trade at %s which is >= %s. Skipping.",
        signalTime, config.getTradeLastEntryTime());
      return;
    }

    Position position = new Position();
    position.setInstrumentId(instrumentId);
    position.setDisplaySymbol(payload.displaySymbol());
    position.setIntent(payload.signal());
    position.setEntryPrice(payload.price());
    position.setEntryTime(payload.timestamp());
    position.setStatus("OPEN");
    position.setContinuity(payload.isContinuity());
    position.setEntryNiftyPrice(lastNiftyPrice);

    int totalQuantity;
    if (config.getBudgetMode() == TradeConfig.BudgetMode.LOTS) {
      totalQuantity = config.getTotalQuantity();
      LOG.infof("💰 [LOTS] Exactly %d lots requested", config.getTotalQuantity());
    } else {
      double currentCapital = config.getBudget() + sessionRealizedPnl;
      int maxAffordable = (int) (currentCapital / (payload.price() * constants.getNiftyLotSize()));

      if ("compound".equalsIgnoreCase(config.getInvestMode())) {
        totalQuantity = maxAffordable;
        LOG.infof("💰 [COMPOUND] Total Qty: %d based on Capital: %.2f and Price: %.2f",
          totalQuantity, currentCapital, payload.price());
      } else {
        totalQuantity = Math.min(config.getTotalQuantity(), maxAffordable);
        LOG.infof("💰 [FIXED] Quantity: %d (Requested: %d, Max Affordable: %d)",
          totalQuantity, config.getTotalQuantity(), maxAffordable);
      }
    }

    if (totalQuantity <= 0) {
      totalQuantity = 1; // Minimum 1 lot
    }
    int pct = config.getPyramidSteps().getFirst();
    int qty = Math.max(1, (totalQuantity * pct) / 100);

    // Place order FIRST via OrderManager, then use filled price
    double filledPrice = payload.price();
    if (orderManager != null) {
      OrderResult orderResult = orderManager.placeOrder(
        String.valueOf(instrumentId), "BUY", qty, "MARKET", payload.price(), payload.timestamp());
      String orderId = orderResult.orderId();
      if (orderId != null && !orderId.isBlank()) {
        OrderResult status = orderManager.getOrderStatus(orderId);
        if (!"FILLED".equals(status.status())) {
          LOG.warnf("⚠️ Entry order %s not filled: %s. Skipping entry.", orderId, status.status());
          return;
        }
        filledPrice = status.price() > 0 ? status.price() : payload.price();
      }
    }

    position.setEntryPrice(filledPrice);
    position.setTotalIntendedQuantity(totalQuantity);
    position.setInitialQuantity(qty);
    position.setRemainingQuantity(qty);
    position.setPyramidStep(0);

    // 🔴 CRITICAL FIX: Since we only buy options (CE or PE), we are always LONG the contract.
    // We want the price to rise regardless of whether it's a LONG or SHORT bias signal.
    // Percentage-based SL and Targets — using filledPrice
    double slVal = filledPrice * (config.getSlPct() / 100.0);
    position.setSlPrice(Math.round((filledPrice - slVal) * 100.0) / 100.0);
    position.setInitialSlPrice(position.getSlPrice());
    position.setTargetPrices(new ArrayList<>());
    for (Double targetProfitPercentage : config.getTargetPct()) {
      double targetExitPrice = filledPrice * (1 + targetProfitPercentage / 100.0);
      position.getTargetPrices().add(Math.round(targetExitPrice * 100.0) / 100.0);
    }

    position.initTrackingFields();
    position.setCycleId(String.format("cycle-%d", ++cycleCounter));
    activePositions.put(instrumentId, position);

    // PERSIST ENTRY
    partialTradesCount++;
    entryCount++;
    tradeRepository.recordTradeEvent(config.isRecordPaperTrade() ? "paper" : "backtest", sessionId, "ENTRY", position, lastNiftyPrice, "New Entry", 0.0, sessionRealizedPnl, payload.timestamp());

    // LOG ENTRY
    LOG.info(TradeFormatter.formatEntry(
      position.getEntryTime(),
      payload.displaySymbol() != null ? payload.displaySymbol() : String.valueOf(instrumentId),
      position.getInitialQuantity(),
      position.getEntryPrice(),
      position.getInitialQuantity() * constants.getNiftyLotSize() * position.getEntryPrice(),
      constants.getNiftyLotSize(),
      config.getPyramidSteps().size() > 1 ? 1 : null,
      config.getPyramidSteps().size() > 1 ? config.getPyramidSteps().size() : null,
      position.isContinuity()
    ));

    // DIAGNOSTIC DUMP
    if (config.isLogActiveIndicator() && !isBacktestMode) {
      Map<String, Object> indicators = latestIndicators.get(instrumentId);
      if (indicators != null) {
        diagnosticService.dumpActiveIndicators(instrumentId, payload.displaySymbol(), indicators);
      } else {
        LOG.warnf("No indicators found for trade diagnostic dump: %d (%s)", instrumentId, payload.displaySymbol());
      }
    }
  }

  private void tryPyramidAdd(Position position, SignalPayload payload) {
    int nextStep = position.getPyramidStep() + 1;
    if (nextStep >= config.getPyramidSteps().size()) {
      return;
    }

    // 🔴 CRITICAL FIX: Unify pyramid logic for option buying
    double priceMoved = payload.price() - position.getEntryPrice();
    if (priceMoved < config.getPyramidConfirmPts()) {
      return;
    }

    int pct = config.getPyramidSteps().get(nextStep);
    int addQty = Math.max(1, (position.getTotalIntendedQuantity() * pct) / 100);

    // Place order via OrderManager, verify fill
    double filledPrice = payload.price();
    if (orderManager != null) {
      OrderResult orderResult = orderManager.placeOrder(
        String.valueOf(payload.instrumentId()), "BUY", addQty, "MARKET", payload.price(), payload.timestamp());
      String orderId = orderResult.orderId();
      if (orderId != null && !orderId.isBlank()) {
        OrderResult status = orderManager.getOrderStatus(orderId);
        if (!"FILLED".equals(status.status())) {
          LOG.warnf("⚠️ Pyramid order %s not filled: %s", orderId, status.status());
          return;
        }
        filledPrice = status.price() > 0 ? status.price() : payload.price();
      }
    }

    double oldTotal = position.getEntryPrice() * position.getRemainingQuantity();
    double newTotal = filledPrice * addQty;
    position.setEntryPrice((oldTotal + newTotal) / (position.getRemainingQuantity() + addQty));
    position.setRemainingQuantity(position.getRemainingQuantity() + addQty);
    position.setInitialQuantity(position.getInitialQuantity() + addQty);
    position.setPyramidStep(nextStep);

    // Recalculate SL/Targets (Always LONG logic for options)
    position.setTargetPrices(new ArrayList<>());
    double slVal = position.getEntryPrice() * (config.getSlPct() / 100.0);
    position.setSlPrice(Math.round((position.getEntryPrice() - slVal) * 100.0) / 100.0);
    position.setInitialSlPrice(position.getSlPrice());
    for (Double targetProfitPercentage : config.getTargetPct()) {
      double targetExitPrice = position.getEntryPrice() * (1 + targetProfitPercentage / 100.0);
      position.getTargetPrices().add(Math.round(targetExitPrice * 100.0) / 100.0);
    }
    // position.setAchievedTargets(0); // REMOVED: Preserve progress

    // PERSIST PYRAMID
    partialTradesCount++;
    entryCount++;
    tradeRepository.recordTradeEvent(config.isRecordPaperTrade() ? "paper" : "backtest", sessionId, "PYRAMID", position, lastNiftyPrice, "Pyramid Add", 0.0, sessionRealizedPnl, payload.timestamp());

    // LOG PYRAMID
    LOG.info(String.format("📈 [%s] PYRAMID Step %d/%d: Added %d lots @ %.2f | New Avg: %.2f | Total Qty: %d",
      DateTimeFormatter.ISO_INSTANT.format(payload.timestamp()),
      nextStep + 1, config.getPyramidSteps().size(), addQty, filledPrice, position.getEntryPrice(), position.getRemainingQuantity()));

    // DIAGNOSTIC DUMP (Pyramid)
    if (config.isLogActiveIndicator() && !isBacktestMode) {
      Map<String, Object> indicators = latestIndicators.get(payload.instrumentId());
      if (indicators != null) {
        diagnosticService.dumpActiveIndicators(payload.instrumentId(), payload.displaySymbol(), indicators);
      }
    }
  }

  public void updateRealtimePricing(MarketTickEvent tickEvent) {
    Candle tick = tickEvent.tickData();
    long instrumentId = tick.getInstrumentId();

    if (instrumentId == constants.getNiftyInstrumentId()) { // Nifty Spot
      this.lastNiftyPrice = tick.getClose();
    }

    Position currentPosition = activePositions.get(instrumentId);
    if (currentPosition == null) {
      return;
    }

    double currentPrice = tick.getClose();
    double high = tick.getHigh();
    double low = tick.getLow();
    Instant timestamp = tick.getTimestamp();

    // Guard 3: EOD Square Off — auto-close at square-off time
    ZonedDateTime tickZdt = timestamp.atZone(ZoneId.of(constants.getTimezone()));
    LocalTime tickTime = tickZdt.toLocalTime();
    LocalTime squareOffTime = LocalTime.parse(config.getTradeSquareOffTime());
    if (!tickTime.isBefore(squareOffTime)) {
      LOG.warnf("⏰ EOD SQUARE OFF Triggered at %s! Force closing position %d.", tickTime, instrumentId);
      closePosition(instrumentId, currentPrice, timestamp, "EOD_SQUARE_OFF", "Auto Square Off at " + config.getTradeSquareOffTime());
      return;
    }

    currentPosition.setCurrentPrice(currentPrice);
    currentPosition.updateExtremes(high, low);

    // 🔴 CRITICAL FIX: Since we only buy options, we are always LONG the contract.
    // We want the price to rise regardless of signal (LONG or SHORT bias).

    // 1. Update PnL (Always close - entry for option buyers)
    double unrealizedPnl = (currentPrice - currentPosition.getEntryPrice()) * currentPosition.getRemainingQuantity() * constants.getNiftyLotSize();
    currentPosition.setUnrealizedPnl(unrealizedPnl);

    if (timestamp.isBefore(currentPosition.getEntryTime())) {
      return;
    }

    // 0. Pre-calculate Indicator Context if TSL is active
    String indicatorContext = "";
    if (config.getTslId() != null && !config.getTslId().isEmpty()) {
      String trailingStopLossId = config.getTslId();
      long targetInstrumentId = trailingStopLossId.startsWith("nifty-") || trailingStopLossId.startsWith("active-")
        ? constants.getNiftyInstrumentId() : instrumentId;
      Map<String, Object> indicatorResults = latestIndicators.get(targetInstrumentId);
      if (indicatorResults != null) {
        String baseIndicatorKey = trailingStopLossId.replace("trade-", "").replace("active-", "").replace("nifty-", "").replace("pe-", "").replace("ce-", "");
        if (indicatorResults.containsKey(baseIndicatorKey)) {
          indicatorContext = String.format(" | %s: %.2f", trailingStopLossId, indicatorResults.get(baseIndicatorKey));
        }
      }
    }

    // 2. Check SL (If price crosses BELOW SL)
    if (low <= currentPosition.getSlPrice()) {
      String reason;
      if (currentPosition.getSlPrice() == currentPosition.getInitialSlPrice()) {
        reason = "STOP_LOSS";
      } else if (currentPosition.getSlPrice() == currentPosition.getEntryPrice()) {
        reason = "BREAK_EVEN";
      } else {
        reason = "TSL_PCT";
      }

      String desc = String.format("(Hit: %.2f | Peak: %.2f%s)", low, currentPosition.getHighestPrice(), indicatorContext);
      closePosition(instrumentId, low, timestamp, reason, desc);
      return;
    }

    // 2.2 Fixed Percentage Trailing SL (ONLY after Target-1)
    if (config.getTslPct() > 0 && currentPosition.getAchievedTargets() >= 1) {
      double newStopLossPrice = currentPosition.getHighestPrice() * (1 - config.getTslPct() / 100.0);
      if (newStopLossPrice > currentPosition.getSlPrice()) {
        currentPosition.setSlPrice(Math.round(newStopLossPrice * 100.0) / 100.0);
        // No log here to avoid noise, just like Python
      }
    }

    // 2.5 Check Indicator TSL (Only after at least one target is hit and trade is in profit)
    if (config.getTslId() != null && !config.getTslId().isEmpty() && currentPosition.getAchievedTargets() >= 1 && currentPosition.getUnrealizedPnl() > 0) {
      String trailingStopLossId = config.getTslId();
      long targetIndicatorId;
      String displayPrefix;
      boolean isNiftyTsl = false;

      if (trailingStopLossId.startsWith("trade-")) {
        targetIndicatorId = instrumentId;
        displayPrefix = "trade-";
      } else if (trailingStopLossId.startsWith("nifty-") || trailingStopLossId.startsWith("active-")) {
        targetIndicatorId = constants.getNiftyInstrumentId();
        displayPrefix = trailingStopLossId.startsWith("nifty-") ? "nifty-" : "active-";
        isNiftyTsl = true;
      } else {
        targetIndicatorId = instrumentId;
        displayPrefix = "trade-";
      }

      Map<String, Object> indicators = latestIndicators.get(targetIndicatorId);
      if (indicators != null) {
        String baseKey = trailingStopLossId.replace("trade-", "").replace("active-", "").replace("nifty-", "").replace("pe-", "").replace("ce-", "");

        if (indicators.containsKey(baseKey)) {
          double indicatorValue = (double) indicators.get(baseKey);

          if (isNiftyTsl) {
            if (currentPosition.getIntent() == SignalType.LONG) { // CE - Exit if Nifty falls below EMA
              double floor = indicatorValue * (1 - config.getTslPct() / 100.0);
              if (lastNiftyPrice <= floor) {
                 String desc = String.format("(%s%s: %.2f | Nifty: %.2f)", displayPrefix, baseKey, indicatorValue, lastNiftyPrice);
                 closePosition(instrumentId, low, timestamp, "TSL_ID", desc);
                 return;
              }
            } else if (currentPosition.getIntent() == SignalType.SHORT) { // PE - Exit if Nifty rises above EMA
              double ceiling = indicatorValue * (1 + config.getTslPct() / 100.0);
              if (lastNiftyPrice >= ceiling) {
                 String desc = String.format("(%s%s: %.2f | Nifty: %.2f)", displayPrefix, baseKey, indicatorValue, lastNiftyPrice);
                 closePosition(instrumentId, low, timestamp, "TSL_ID", desc);
                 return;
              }
            }
          } else {
            // Trade-based TSL (On the option itself)
            double floor = indicatorValue * (1 - config.getTslPct() / 100.0);
            if (low <= floor) {
              String desc = String.format("(%s%s: %.2f)", displayPrefix, baseKey, indicatorValue);
              closePosition(instrumentId, low, timestamp, "TSL_ID", desc);
              return;
            }
          }
        }
      }
    }
    // 3. Check Targets (If price crosses ABOVE target)
    while (currentPosition.getAchievedTargets() < currentPosition.getTargetPrices().size()) {
      double nextTarget = currentPosition.getTargetPrices().get(currentPosition.getAchievedTargets());
      if (high >= nextTarget) {
        // Target Hit!
        currentPosition.setAchievedTargets(currentPosition.getAchievedTargets() + 1);

        if (currentPosition.getAchievedTargets() == 1 && config.isUseBe()) {
          currentPosition.setSlPrice(currentPosition.getEntryPrice());
          LOG.info(TradeFormatter.formatBreakeven(timestamp, currentPosition.getSlPrice()));
        }

        int closeQty = Math.max(1, currentPosition.getInitialQuantity() / (config.getTargetPct().size() + 1));
        closeQty = Math.min(closeQty, currentPosition.getRemainingQuantity());

        // Check if this target hit exhausts the position
        String reason = "TARGET_" + currentPosition.getAchievedTargets();
        String desc = "";
        if (closeQty == currentPosition.getRemainingQuantity()) {
            reason = "EXIT";
            desc = "Exhausted via Target " + currentPosition.getAchievedTargets();
        } else {
            desc = String.format("%.2f", high);
        }

        closeFractional(instrumentId, high, timestamp, reason, closeQty, desc);

        if (!activePositions.containsKey(instrumentId)) {
          break;
        }
      } else {
        break;
      }
    }
  }

  public void onIndicatorsUpdated(@Observes IndicatorsUpdatedEvent event) {
    latestIndicators.put(event.instrumentId(), event.latestIndicators());
  }

  private void closeFractional(long instrumentId, double exitPrice, Instant timestamp, String reason, int quantity, String reasonDesc) {
    Position currentPosition = activePositions.get(instrumentId);
    if (currentPosition == null) {
      return;
    }

    int closeQty = Math.min(quantity, currentPosition.getRemainingQuantity());
    if (closeQty <= 0 && !reason.equals("EXIT")) {
      return;
    }

    // Place exit order via OrderManager, use filled price for PnL
    double filledPrice = exitPrice;
    if (orderManager != null && closeQty > 0) {
      OrderResult orderResult = orderManager.placeOrder(
        String.valueOf(instrumentId), "SELL", closeQty, "MARKET", exitPrice, timestamp);
      String orderId = orderResult.orderId();
      if (orderId != null && !orderId.isBlank()) {
        OrderResult status = orderManager.getOrderStatus(orderId);
        if ("FILLED".equals(status.status())) {
          filledPrice = status.price() > 0 ? status.price() : exitPrice;
        } else {
          LOG.warnf("⚠️ Exit order %s not filled: %s. Using signal price.", orderId, status.status());
        }
      }
    }

    // 🔴 CRITICAL FIX: Since we only buy options, we are always LONG the contract.
    double actionPnl = (filledPrice - currentPosition.getEntryPrice()) * closeQty * constants.getNiftyLotSize();

    currentPosition.setRealizedPnl(currentPosition.getRealizedPnl() + actionPnl);
    sessionRealizedPnl += actionPnl;
    currentPosition.setRemainingQuantity(currentPosition.getRemainingQuantity() - closeQty);

    // Update Detailed History
    if (reason.startsWith("TARGET")) {
      Position.TargetHit hit = new Position.TargetHit(
        currentPosition.getAchievedTargets(),
        timestamp,
        exitPrice,
        closeQty,
        actionPnl,
        lastNiftyPrice,
        reason
      );
      currentPosition.getTargetHits().add(hit);
    }

    // PERSIST EXIT/TARGET
    partialTradesCount++;
    exitCount++;
    tradeRepository.recordTradeEvent(config.isRecordPaperTrade() ? "paper" : "backtest", sessionId, reason, currentPosition, lastNiftyPrice, reason, actionPnl, sessionRealizedPnl, timestamp);

    // LOG TARGET/EXIT
    if (reason.startsWith("TARGET")) {
      LOG.info(TradeFormatter.formatTarget(
        timestamp,
        currentPosition.getAchievedTargets(),
        currentPosition.getDisplaySymbol() != null ? currentPosition.getDisplaySymbol() : String.valueOf(instrumentId),
        closeQty,
        exitPrice,
        closeQty * constants.getNiftyLotSize() * exitPrice,
        constants.getNiftyLotSize(),
        actionPnl
      ));
    } else {
      LOG.info(TradeFormatter.formatExit(
        timestamp,
        reason,
        currentPosition.getDisplaySymbol() != null ? currentPosition.getDisplaySymbol() : String.valueOf(instrumentId),
        closeQty,
        exitPrice,
        closeQty * constants.getNiftyLotSize() * exitPrice,
        constants.getNiftyLotSize(),
        actionPnl,
        currentPosition.getRealizedPnl(),
        sessionRealizedPnl,
        reasonDesc
      ));
    }

    if (currentPosition.getRemainingQuantity() <= 0) {
      Position.ExitInfo exit = new Position.ExitInfo(
        timestamp,
        exitPrice,
        closeQty,
        actionPnl,
        reason,
        reasonDesc,
        lastNiftyPrice
      );
      currentPosition.setExitInfo(exit);
      currentPosition.setStatus(reason);

      // ADD FULL CYCLE TO HISTORY
      tradesHistory.add(currentPosition);

      activePositions.remove(instrumentId);
    }
  }

  public void closePosition(long instrumentId, double exitPrice, Instant timestamp, String reason, String reasonDesc) {
    Position currentPosition = activePositions.get(instrumentId);
    if (currentPosition != null) {
      closeFractional(instrumentId, exitPrice, timestamp, reason, currentPosition.getRemainingQuantity(), reasonDesc);
    }
  }

  public void handleEod(long instrumentId, double exitPrice, Instant timestamp) {
    Position currentPosition = activePositions.get(instrumentId);
    if (currentPosition == null) {
      return;
    }

    LOG.info(TradeFormatter.formatEod(
      currentPosition.getDisplaySymbol() != null ? currentPosition.getDisplaySymbol() : String.valueOf(instrumentId),
      exitPrice,
      timestamp
    ));

    closePosition(instrumentId, exitPrice, timestamp, "EOD", "End of Day Settlement");
  }
}
