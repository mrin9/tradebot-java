package org.tradebot.logic;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;
import org.tradebot.core.config.TradeConfig;
import org.tradebot.models.Candle;
import org.tradebot.models.enums.SignalType;
import org.tradebot.strategies.TripleConfirmationStrategy;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@QuarkusTest
public class TripleConfirmationStrategyTest {

  @Inject
  TripleConfirmationStrategy strategy;

  @Inject
  TradeConfig tradeConfig;

  @Test
  public void testStartTimeGuardSuppression() {
    // Set start time to 09:20:00
    tradeConfig.setTradeStartTime("09:20:00");

    // Create a candle at 09:18:00 IST on 2026-03-19
    // IST = UTC + 5:30
    // 09:18:00 IST = 03:48:00 UTC
    Instant instant = Instant.parse("2026-03-19T03:48:00Z");
    Candle candle = new Candle();
    candle.setTimestamp(instant);
    candle.setClose(23000.0);

    // Indicators meeting all locks for SHORT
    Map<String, Double> indicators = new HashMap<>();
    indicators.put("nifty-ema-5", 23611.0);
    indicators.put("nifty-ema-21", 23743.0);
    indicators.put("ce-ema-5", 441.0);
    indicators.put("ce-ema-21", 531.0);
    indicators.put("pe-ema-5", 129.0);
    indicators.put("pe-ema-21", 94.0);
    indicators.put("meta-is-warming-up", 0.0); // 0.0 for false

    SignalType signal = strategy.shouldEnter(candle, indicators);

    // Should be NEUTRAL because 09:18 < 09:20
    assertThat(signal).isEqualTo(SignalType.NEUTRAL);
  }

  @Test
  public void testStartTimeGuardAllowance() {
    tradeConfig.setTradeStartTime("09:20:00");

    // Create a candle at 09:21:00 IST
    // 09:21:00 IST = 03:51:00 UTC
    Instant instant = Instant.parse("2026-03-19T03:51:00Z");
    Candle candle = new Candle();
    candle.setTimestamp(instant);
    candle.setClose(23000.0);

    // Indicators meeting all locks for SHORT
    Map<String, Double> indicators = new HashMap<>();
    indicators.put("nifty-ema-5", 23611.0);
    indicators.put("nifty-ema-21", 23743.0);
    indicators.put("ce-ema-5", 441.0);
    indicators.put("ce-ema-21", 531.0);
    indicators.put("ce-ema-5-prev", 450.0);
    indicators.put("ce-ema-21-prev", 530.0);
    indicators.put("pe-ema-5", 129.0);
    indicators.put("pe-ema-21", 94.0);
    indicators.put("pe-ema-5-prev", 90.0);
    indicators.put("pe-ema-21-prev", 100.0);
    indicators.put("meta-is-warming-up", 0.0);

    SignalType signal = strategy.shouldEnter(candle, indicators);

    // Should NOT be NEUTRAL because 09:21 >= 09:20
    assertThat(signal).isEqualTo(SignalType.SHORT);
  }

  @Test
  public void testContinuitySignal() {
    // Create a candle at 09:25:00 IST
    Instant instant = Instant.parse("2026-03-19T03:55:00Z");
    Candle candle = new Candle();
    candle.setTimestamp(instant);
    candle.setClose(23000.0);

    // Indicators for LONG continuity (Already crossed in prev, and first live candle)
    Map<String, Double> indicators = new HashMap<>();
    // Spot
    indicators.put("nifty-ema-5", 23150.0);
    indicators.put("nifty-ema-21", 23100.0);
    // CE
    indicators.put("ce-ema-5", 180.0);
    indicators.put("ce-ema-21", 170.0);
    indicators.put("ce-ema-5-prev", 175.0);
    indicators.put("ce-ema-21-prev", 165.0);
    // PE
    indicators.put("pe-ema-5", 350.0);
    indicators.put("pe-ema-21", 360.0);
    indicators.put("pe-ema-5-prev", 355.0);
    indicators.put("pe-ema-21-prev", 365.0);

    indicators.put("meta-is-warming-up", 0.0); // Now live

    // Reset the strategy state for this test case
    strategy.resetWarmingUp();

    // First call to shouldEnter after warmup (will trigger isFirstLiveCandle)
    // Resetting the strategy state by re-instantiating if possible,
    // but here we just rely on the first call after injection or manual reset.
    // TripleConfirmationStrategy.wasWarmingUp is private, so we might need a reset method
    // or just acknowledge it's the first call in this test run.

    SignalType signal = strategy.shouldEnter(candle, indicators);

    // Since wasWarmingUp defaults to true, this first call with meta-is-warming-up=0 should trigger it.
    assertThat(signal).isEqualTo(SignalType.LONG_CONT);
  }
}
