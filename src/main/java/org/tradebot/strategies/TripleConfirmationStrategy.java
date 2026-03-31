package org.tradebot.strategies;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.LocalTime;
import java.util.Map;
import org.tradebot.core.config.TradeConfig;
import org.tradebot.models.Candle;
import org.tradebot.models.Position;
import org.tradebot.models.enums.SignalType;
import org.tradebot.utils.DateUtils;

@ApplicationScoped
public class TripleConfirmationStrategy implements TradingStrategy {

  @Inject
  TradeConfig tradeConfig;

  private boolean wasWarmingUp = true;

  public void resetWarmingUp() {
    this.wasWarmingUp = true;
  }

  @Override
  public SignalType shouldEnter(Candle current, Map<String, Double> indicators) {
    // Market Open Stability Guard
    LocalTime candleTime = DateUtils.instantToIst(current.getTimestamp()).toLocalTime();
    LocalTime startTime = LocalTime.parse(tradeConfig.getTradeStartTime());
    if (candleTime.isBefore(startTime)) {
      return SignalType.NEUTRAL;
    }

    boolean isWarmingUp = isWarmingUp(indicators);

    Double spotFast = indicators.get("nifty-ema-5");
    Double spotSlow = indicators.get("nifty-ema-21");

    Double ceFast = indicators.get("ce-ema-5");
    Double ceSlow = indicators.get("ce-ema-21");
    Double ceFPrev = indicators.get("ce-ema-5-prev");
    Double ceSPrev = indicators.get("ce-ema-21-prev");

    Double peFast = indicators.get("pe-ema-5");
    Double peSlow = indicators.get("pe-ema-21");
    Double peFPrev = indicators.get("pe-ema-5-prev");
    Double peSPrev = indicators.get("pe-ema-21-prev");

    if (anyNull(spotFast, spotSlow, ceFast, ceSlow, ceFPrev, ceSPrev, peFast, peSlow, peFPrev, peSPrev)) {
      return SignalType.NEUTRAL;
    }

    boolean isFirstLiveCandle = !isWarmingUp && wasWarmingUp;
    wasWarmingUp = isWarmingUp;

    // Check CALL Entry
    boolean crossoverCe = (ceFPrev <= ceSPrev) && (ceFast > ceSlow);
    boolean continuationCe = isFirstLiveCandle && (ceFast > ceSlow);
    if (crossoverCe || continuationCe) {
      if (spotFast > spotSlow && peFast < peSlow) {
        return continuationCe ? SignalType.LONG_CONT : SignalType.LONG;
      }
    }

    // Check PUT Entry
    boolean crossoverPe = (peFPrev <= peSPrev) && (peFast > peSlow);
    boolean continuationPe = isFirstLiveCandle && (peFast > peSlow);
    if (crossoverPe || continuationPe) {
      if (spotFast < spotSlow && ceFast < ceSlow) {
        return continuationPe ? SignalType.SHORT_CONT : SignalType.SHORT;
      }
    }

    return SignalType.NEUTRAL;
  }

  @Override
  public boolean shouldExit(Position pos, Candle current, Map<String, Double> indicators) {
    // Use trade- prefixed indicators to ensure we track the specifically traded instrument,
    // even if it drifts from the current ATM choice.
    Double tradeFast = indicators.get("trade-ema-5");
    Double tradeSlow = indicators.get("trade-ema-21");
    Double tradeFPrev = indicators.get("trade-ema-5-prev");
    Double tradeSPrev = indicators.get("trade-ema-21-prev");

    if (anyNull(tradeFast, tradeSlow, tradeFPrev, tradeSPrev)) {
      return false;
    }

    // Exit on bearish crossover for the TRADED instrument
    return (tradeFPrev >= tradeSPrev) && (tradeFast < tradeSlow);
  }

  private boolean anyNull(Object... objects) {
    for (Object o : objects) {
      if (o == null) {
        return true;
      }
    }
    return false;
  }

  private boolean isWarmingUp(Map<String, Double> indicators) {
    return indicators.getOrDefault("meta-is-warming-up", 0.0) > 0;
  }
}
