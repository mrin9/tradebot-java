package org.tradebot.logic;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.tradebot.core.config.MarketConstants;
import org.tradebot.core.config.TradeConfig;
import org.tradebot.events.IndicatorsUpdatedEvent;
import org.tradebot.events.MarketTickEvent;
import org.tradebot.events.SignalEvent;
import org.tradebot.models.Candle;
import org.tradebot.models.Position;
import org.tradebot.models.SignalPayload;
import org.tradebot.models.enums.SignalType;
import org.tradebot.services.PositionManager;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@QuarkusTest
public class PositionManagerTest {

  @Inject
  PositionManager positionManager;

  @Inject
  TradeConfig config;

  @Inject
  MarketConstants constants;

  @BeforeEach
  public void setup() {
    positionManager.clearStateForTesting();
    config.setSlPct(20.0);
    config.setTargetPct(List.of(40.0, 80.0));
    config.setPyramidSteps(List.of(100));
    config.setTotalQuantity(100);
    config.setBudget(10000000.0); // 10M budget to avoid limiting in basic tests
    config.setUseBe(true);
    config.setTslId(null);
    config.setTslPct(0.0);
  }

  @Test
  public void testLongIntentCycle() {
    Instant now = Instant.now();
    long niftyId = 99001L; // Stable test instrument ID for NIFTY

    // 1. Entry Signal
    SignalPayload entrySignal = createSignal(SignalType.LONG, 100.0, now, niftyId, "NIFTY");

    positionManager.onSignalReceived(new SignalEvent(entrySignal));

    Position pos = positionManager.getActivePosition(niftyId);
    assertThat(pos).isNotNull();
    assertThat(pos.getRemainingQuantity()).isEqualTo(100);

    // 2. Break-Even & Target 1 Hit (Entry 100 + Target 40 = 140)
    Candle tick = new Candle();
    tick.setInstrumentId(niftyId);
    tick.setClose(141.0);
    tick.setHigh(141.0);
    tick.setLow(141.0);
    tick.setTimestamp(now.plusSeconds(180));

    positionManager.updateRealtimePricing(new MarketTickEvent(tick, false));

    pos = positionManager.getActivePosition(niftyId);
    assertThat(pos).isNotNull();
    assertThat(pos.getAchievedTargets()).isEqualTo(1);
    assertThat(pos.getSlPrice()).isEqualTo(100.0); // Break-even!

    // 3. Exit via Signal EXIT
    SignalPayload exitSignal = createSignal(SignalType.EXIT, 120.0, now.plusSeconds(300), niftyId, "NIFTY");

    positionManager.onSignalReceived(new SignalEvent(exitSignal));

    pos = positionManager.getActivePosition(niftyId);
    assertThat(pos).isNull();
  }

  @Test
  public void testFractionalExit() {
    Instant now = Instant.now();
    long niftyId = 99001L;

    config.setSlPct(20.0);
    config.setTargetPct(List.of(10.0, 20.0, 30.0));
    config.setPyramidSteps(List.of(100));

    SignalPayload entrySignal = createSignal(SignalType.LONG, 100.0, now, niftyId, "NIFTY");

    positionManager.onSignalReceived(new SignalEvent(entrySignal));

    // 2. Hit Target 1 (110) -> Closes 100/4 = 25. Rem: 75
    Candle t1 = new Candle();
    t1.setInstrumentId(niftyId);
    t1.setClose(110.0);
    t1.setHigh(110.0);
    t1.setLow(110.0);
    t1.setTimestamp(now.plusSeconds(60));
    positionManager.updateRealtimePricing(new MarketTickEvent(t1, false));
    assertThat(positionManager.getActivePosition(niftyId).getRemainingQuantity()).isEqualTo(75);

    // 3. Hit Target 2 (120) -> Closes 25. Rem: 50
    Candle t2 = new Candle();
    t2.setInstrumentId(niftyId);
    t2.setClose(120.0);
    t2.setHigh(120.0);
    t2.setLow(120.0);
    t2.setTimestamp(now.plusSeconds(120));
    positionManager.updateRealtimePricing(new MarketTickEvent(t2, false));
    assertThat(positionManager.getActivePosition(niftyId).getRemainingQuantity()).isEqualTo(50);
  }

  @Test
  public void testPnlAccuracy() {
    long niftyId = 99001L;
    int lotSize = constants.getNiftyLotSize();

    SignalPayload entry = createSignal(SignalType.LONG, 100.0, Instant.now(), niftyId, "NIFTY");
    positionManager.onSignalReceived(new SignalEvent(entry));

    // Tick at 110. Pnl = (110-100) * 100 * lotSize
    Candle tick = new Candle();
    tick.setInstrumentId(niftyId);
    tick.setClose(110.0);
    tick.setHigh(110.0);
    tick.setLow(110.0);
    tick.setTimestamp(Instant.now());

    positionManager.updateRealtimePricing(new MarketTickEvent(tick, false));

    Position pos = positionManager.getActivePosition(niftyId);
    double expectedUnrealized = 10.0 * 100 * lotSize;
    assertThat(pos.getUnrealizedPnl()).isEqualTo(expectedUnrealized);

    // Exit at 105. Realized Pnl = (105-100) * 100 * lotSize
    SignalPayload exit = createSignal(SignalType.EXIT, 105.0, Instant.now(), niftyId, "NIFTY");
    positionManager.onSignalReceived(new SignalEvent(exit));

    double expectedRealized = 5.0 * 100 * lotSize;
    assertThat(positionManager.getTradesHistory().getFirst().getRealizedPnl()).isEqualTo(expectedRealized);
  }

  @Test
  public void testActionCycleSessionPnlAccumulation() {
    long niftyId = 99001L;
    int lotSize = constants.getNiftyLotSize();
    Instant now = Instant.now();

    // Configure fractional targets
    config.setSlPct(20.0);
    config.setTargetPct(List.of(10.0, 20.0));
    config.setPyramidSteps(List.of(100)); // QTY = 100
    config.setTotalQuantity(100);

    // 1. Enter LONG @ 100
    SignalPayload entrySignal = createSignal(SignalType.LONG, 100.0, now, niftyId, "NIFTY");
    positionManager.onSignalReceived(new SignalEvent(entrySignal));

    // 2. T1 Hit @ 110 (Closes 100/3 = 33 qty)
    Candle t1 = new Candle();
    t1.setInstrumentId(niftyId);
    t1.setClose(110.0);
    t1.setHigh(110.0);
    t1.setLow(110.0);
    t1.setTimestamp(now.plusSeconds(60));
    positionManager.updateRealtimePricing(new MarketTickEvent(t1, false));

    Position activePos = positionManager.getActivePosition(niftyId);
    assertThat(activePos).isNotNull();
    assertThat(activePos.getRemainingQuantity()).isEqualTo(67);

    // chunk1 = (110 - 100) * 33 * lotSize = 10 * 33 * 65?
    double chunk1Pnl = (110.0 - 100.0) * 33 * lotSize;

    // History is NO LONGER populated for intermediate targets. Use getTargetHits() instead.
    Position.TargetHit t1Hit = activePos.getTargetHits().getFirst();
    assertThat(t1Hit.actionPnl()).isEqualTo(chunk1Pnl);
    assertThat(activePos.getRealizedPnl()).isEqualTo(chunk1Pnl); // Cycle PnL so far
    assertThat(positionManager.getSessionRealizedPnl()).isEqualTo(chunk1Pnl); // Session PnL so far

    // 3. T2 Hit @ 120 (Closes another 33 qty)
    Candle t2 = new Candle();
    t2.setInstrumentId(niftyId);
    t2.setClose(120.0);
    t2.setHigh(120.0);
    t2.setLow(120.0);
    t2.setTimestamp(now.plusSeconds(120));
    positionManager.updateRealtimePricing(new MarketTickEvent(t2, false));

    assertThat(activePos.getRemainingQuantity()).isEqualTo(34);

    double chunk2Pnl = (120.0 - 100.0) * 33 * lotSize;
    Position.TargetHit t2Hit = activePos.getTargetHits().get(1);

    assertThat(t2Hit.actionPnl()).isEqualTo(chunk2Pnl); // Action PnL 2
    assertThat(activePos.getRealizedPnl()).isEqualTo(chunk1Pnl + chunk2Pnl); // Cycle PnL
    assertThat(positionManager.getSessionRealizedPnl()).isEqualTo(chunk1Pnl + chunk2Pnl); // Session PnL

    // 4. Force exit remaining 34 qty @ 90 by throwing an EXIT signal
    SignalPayload exitSignal = createSignal(SignalType.EXIT, 90.0, now.plusSeconds(180), niftyId, "NIFTY");
    positionManager.onSignalReceived(new SignalEvent(exitSignal));

    assertThat(positionManager.getActivePosition(niftyId)).isNull(); // Closed fully

    double chunk3Pnl = (90.0 - 100.0) * 34 * lotSize; // This will be negative
    Position finalCycle = positionManager.getTradesHistory().getFirst();

    assertThat(finalCycle.getExitInfo().actionPnl()).isEqualTo(chunk3Pnl);
    // Cycle PnL represents total sum of that entry till fully closed
    double expectedFinalCyclePnl = chunk1Pnl + chunk2Pnl + chunk3Pnl;

    assertThat(positionManager.getSessionRealizedPnl()).isEqualTo(expectedFinalCyclePnl);
  }

  @Test
  public void testIntraCandleSlHit() {
    long niftyId = 99001L;
    int lotSize = constants.getNiftyLotSize();

    SignalPayload entry = createSignal(SignalType.LONG, 100.0, Instant.now().minusSeconds(60), niftyId, "NIFTY");
    config.setSlPct(10.0);
    positionManager.onSignalReceived(new SignalEvent(entry));

    // Candle: Low=85 breaches SL (90)
    Candle candle = new Candle();
    candle.setInstrumentId(niftyId);
    candle.setOpen(105.0);
    candle.setHigh(110.0);
    candle.setLow(85.0);
    candle.setClose(102.0);
    candle.setTimestamp(Instant.now());

    positionManager.updateRealtimePricing(new MarketTickEvent(candle, false));

    assertThat(positionManager.getActivePosition(niftyId)).isNull();
    Position lastTrade = positionManager.getTradesHistory().getFirst();
    assertThat(lastTrade.getStatus()).isEqualTo("STOP_LOSS");

    double expectedPnl = (90.0 - 100.0) * 100 * lotSize;
    assertThat(lastTrade.getRealizedPnl()).isEqualTo(expectedPnl);
  }

  @Test
  public void testIndicatorTslRealistic() {
    long niftyId = constants.getNiftyInstrumentId();
    long niftyOptId = 99001L;

    // 1. Setup Nifty-based TSL
    config.setTslId("active-ema-5");
    config.setTslPct(0.01);
    config.setTargetPct(List.of(20.0, 40.0));
    config.setUseBe(false);

    // 2. Buy Option @ 200
    SignalPayload entry = createSignal(SignalType.LONG, 200.0, Instant.now().minusSeconds(300), niftyOptId, "NIFTY24MAR23350CE");
    positionManager.onSignalReceived(new SignalEvent(entry));

    // 3. Update Nifty Spot to 23400
    Candle spotTick = new Candle();
    spotTick.setInstrumentId(niftyId);
    spotTick.setClose(23400.0);
    spotTick.setTimestamp(Instant.now().minusSeconds(240));
    positionManager.updateRealtimePricing(new MarketTickEvent(spotTick, false));

    // 4. Hit Target 1 for Option (200 + 40 = 240)
    Candle optTick1 = new Candle();
    optTick1.setInstrumentId(niftyOptId);
    optTick1.setClose(250.0);
    optTick1.setHigh(250.0);
    optTick1.setLow(245.0);
    optTick1.setTimestamp(Instant.now().minusSeconds(180));
    positionManager.updateRealtimePricing(new MarketTickEvent(optTick1, false));

    // 5. Update indicators: EMA-5 is 23395
    Map<String, Object> indicators = new HashMap<>();
    indicators.put("ema-5", 23395.0);
    positionManager.onIndicatorsUpdated(new IndicatorsUpdatedEvent(niftyId, indicators, Instant.now()));

    // 6. Nifty Spot falls to 23380 (Breaches 23395 - 10 = 23385)
    Candle spotTick2 = new Candle();
    spotTick2.setInstrumentId(niftyId);
    spotTick2.setClose(23380.0);
    spotTick2.setTimestamp(Instant.now().minusSeconds(60));
    positionManager.updateRealtimePricing(new MarketTickEvent(spotTick2, false));

    // 7. Option Tick at 230. Should trigger TSL because Nifty is at 23380.
    Candle optTick2 = new Candle();
    optTick2.setInstrumentId(niftyOptId);
    optTick2.setClose(230.0);
    optTick2.setLow(230.0);
    optTick2.setTimestamp(Instant.now());
    positionManager.updateRealtimePricing(new MarketTickEvent(optTick2, false));

    assertThat(positionManager.getActivePosition(niftyOptId)).isNull();
    Position lastTrade = positionManager.getTradesHistory().getFirst();
    assertThat(lastTrade.getStatus()).isEqualTo("TSL_ID");
    // total realized PnL = PnL(Target 1 @ 240) + PnL(TSL @ 230)
    double target1Pnl = (240.0 - 200.0) * 33 * constants.getNiftyLotSize();
    double tslPnl = (230.0 - 200.0) * 67 * constants.getNiftyLotSize();
    assertThat(lastTrade.getRealizedPnl()).isEqualTo(target1Pnl + tslPnl);
  }

  @Test
  public void testIndicatorTslShortRealistic() {
    long niftyId = constants.getNiftyInstrumentId();
    long peOptId = 99002L;

    // 1. Setup Nifty-based TSL
    config.setTslId("active-ema-5");
    config.setTslPct(0.01);
    config.setTargetPct(List.of(20.0, 40.0));
    config.setUseBe(false);

    // 2. Buy PE Option @ 200 (Short Bias)
    SignalPayload entry = createSignal(SignalType.SHORT, 200.0, Instant.now().minusSeconds(300), peOptId, "NIFTY24MAR23350PE");
    positionManager.onSignalReceived(new SignalEvent(entry));

    // 3. Update Nifty Spot to 23300
    Candle spotTick = new Candle();
    spotTick.setInstrumentId(niftyId);
    spotTick.setClose(23300.0);
    spotTick.setTimestamp(Instant.now().minusSeconds(240));
    positionManager.updateRealtimePricing(new MarketTickEvent(spotTick, false));

    // 4. Hit Target 1 for Option (200 + 40 = 240)
    Candle optTick1 = new Candle();
    optTick1.setInstrumentId(peOptId);
    optTick1.setClose(250.0);
    optTick1.setHigh(250.0);
    optTick1.setLow(245.0);
    optTick1.setTimestamp(Instant.now().minusSeconds(180));
    positionManager.updateRealtimePricing(new MarketTickEvent(optTick1, false));

    // 5. Update indicators: EMA-5 is 23310
    Map<String, Object> indicators = new HashMap<>();
    indicators.put("ema-5", 23310.0);
    positionManager.onIndicatorsUpdated(new IndicatorsUpdatedEvent(niftyId, indicators, Instant.now()));

    // 6. Nifty Spot rises to 23320 (Breaches 23310 + 5 = 23315)
    Candle spotTick2 = new Candle();
    spotTick2.setInstrumentId(niftyId);
    spotTick2.setClose(23320.0);
    spotTick2.setTimestamp(Instant.now().minusSeconds(60));
    positionManager.updateRealtimePricing(new MarketTickEvent(spotTick2, false));

    // 7. Option Tick at 225. Should trigger TSL because Nifty rose too much.
    Candle optTick2 = new Candle();
    optTick2.setInstrumentId(peOptId);
    optTick2.setClose(225.0);
    optTick2.setLow(225.0);
    optTick2.setTimestamp(Instant.now());
    positionManager.updateRealtimePricing(new MarketTickEvent(optTick2, false));

    assertThat(positionManager.getActivePosition(peOptId)).isNull();
    Position lastTrade = positionManager.getTradesHistory().getFirst();
    assertThat(lastTrade.getStatus()).isEqualTo("TSL_ID");
    // total realized PnL = PnL(Target 1 @ 240) + PnL(TSL @ 225)
    double target1Pnl = (240.0 - 200.0) * 33 * constants.getNiftyLotSize();
    double tslPnl = (225.0 - 200.0) * 67 * constants.getNiftyLotSize();
    assertThat(lastTrade.getRealizedPnl()).isEqualTo(target1Pnl + tslPnl);
  }

  @Test
  public void testIndicatorTslOnOption() {
    long optionId = 12345L;
    // Use trade- prefix for Option
    config.setTslId("trade-ema-5");
    config.setTslPct(0.01);
    config.setUseBe(false);

    SignalPayload entry = createSignal(SignalType.LONG, 100.0, Instant.now().minusSeconds(120), optionId, "NIFTY-OPT");
    positionManager.onSignalReceived(new SignalEvent(entry));

    // 1. Hit Target 1
    Candle t1 = new Candle();
    t1.setInstrumentId(optionId);
    t1.setClose(140.0);
    t1.setHigh(140.0);
    t1.setLow(140.0);
    t1.setTimestamp(Instant.now().minusSeconds(60));
    positionManager.updateRealtimePricing(new MarketTickEvent(t1, false));

    // 2. Update indicators for the OPTION ID with raw "ema-5" key
    Map<String, Object> indicators = new HashMap<>();
    indicators.put("ema-5", 145.0);
    positionManager.onIndicatorsUpdated(new IndicatorsUpdatedEvent(optionId, indicators, Instant.now()));

    // 3. Tick breaches (145-2 = 143)
    Candle tick = new Candle();
    tick.setInstrumentId(optionId);
    tick.setClose(142.0);
    tick.setLow(142.0);
    tick.setTimestamp(Instant.now());
    positionManager.updateRealtimePricing(new MarketTickEvent(tick, false));

    assertThat(positionManager.getActivePosition(optionId)).isNull();
    assertThat(positionManager.getTradesHistory().getFirst().getStatus()).isEqualTo("TSL_ID");
  }

  @Test
  public void testIndicatorTslNoFallback() {
    long optionId = 12345L;
    long niftyId = constants.getNiftyInstrumentId();


    config.setTslId("trade-ema-5");
    config.setTslPct(0.01);
    config.setUseBe(false);

    SignalPayload entry = createSignal(SignalType.LONG, 100.0, Instant.now().minusSeconds(120), optionId, "NIFTY-OPT");
    positionManager.onSignalReceived(new SignalEvent(entry));

    // Hit Target 1
    Candle t1 = new Candle();
    t1.setInstrumentId(optionId);
    t1.setClose(140.0);
    t1.setHigh(140.0);
    t1.setLow(140.0);
    t1.setTimestamp(Instant.now().minusSeconds(60));
    positionManager.updateRealtimePricing(new MarketTickEvent(t1, false));

    // Update ONLY Spot indicators
    Map<String, Object> spotInds = new HashMap<>();
    spotInds.put("ema-5", 150.0);
    positionManager.onIndicatorsUpdated(new IndicatorsUpdatedEvent(niftyId, spotInds, Instant.now()));

    // Tick at 144 (would breach 150-2=148 if fallback existed, but should hold)
    Candle tick = new Candle();
    tick.setInstrumentId(optionId);
    tick.setClose(144.0);
    tick.setLow(144.0);
    tick.setHigh(146.0);
    tick.setTimestamp(Instant.now());
    positionManager.updateRealtimePricing(new MarketTickEvent(tick, false));

    assertThat(positionManager.getActivePosition(optionId)).isNotNull(); // Still open! No fallback.
  }

  @Test
  public void testShortSignalPeLogic() {
    long peId = 54321L;
    config.setSlPct(10.0);
    config.setTargetPct(List.of(20.0));

    SignalPayload entry = createSignal(SignalType.SHORT, 100.0, Instant.now().minusSeconds(60), peId, "PE-OPT");
    positionManager.onSignalReceived(new SignalEvent(entry));

    Position pos = positionManager.getActivePosition(peId);
    // Correct logic: SL should be 90 (100 - 10), NOT 110!
    assertThat(pos.getSlPrice()).isEqualTo(90.0);
    // Target should be 120 (100 + 20), NOT 80!
    assertThat(pos.getTargetPrices().getFirst()).isEqualTo(120.0);

    // 2. Price rises to 110. Pnl should be POSITIVE.
    Candle tick = new Candle();
    tick.setInstrumentId(peId);
    tick.setClose(110.0);
    tick.setHigh(110.0);
    tick.setLow(110.0);
    tick.setTimestamp(Instant.now());
    positionManager.updateRealtimePricing(new MarketTickEvent(tick, false));

    double expectedPnl = 10.0 * 100 * constants.getNiftyLotSize();
    assertThat(pos.getUnrealizedPnl()).isEqualTo(expectedPnl);

    // 3. Price falls to 89. Should hit SL.
    Candle slTick = new Candle();
    slTick.setInstrumentId(peId);
    slTick.setClose(89.0);
    slTick.setLow(89.0);
    slTick.setHigh(91.0);
    slTick.setTimestamp(Instant.now());
    positionManager.updateRealtimePricing(new MarketTickEvent(slTick, false));

    assertThat(positionManager.getActivePosition(peId)).isNull();
    assertThat(positionManager.getTradesHistory().getFirst().getStatus()).isEqualTo("STOP_LOSS");
  }

  @Test
  public void testSlHitInSameMinute() {
    long niftyId = 99001L;
    Instant now = Instant.now();

    // 1. Enter LONG @ 100
    SignalPayload entry = createSignal(SignalType.LONG, 100.0, now, niftyId, "NIFTY");
    config.setSlPct(10.0); // SL @ 90
    positionManager.onSignalReceived(new SignalEvent(entry));

    // 2. Tick at 85 within SAME MINUTE (now + 30s)
    Candle tick = new Candle();
    tick.setInstrumentId(niftyId);
    tick.setClose(85.0);
    tick.setLow(85.0);
    tick.setTimestamp(now.plusSeconds(30));

    positionManager.updateRealtimePricing(new MarketTickEvent(tick, false));

    // BUG: In current Java version, this will stay OPEN because of the Minute-level guard.
    // It SHOULD be NULL (closed).
    assertThat(positionManager.getActivePosition(niftyId)).isNull();
  }

  @Test
  public void testBudgetLimitInFixedMode() {
    long niftyId = 99001L;
    Instant now = Instant.now();

    // Budget=10,000. Price=100. LotSize=65.
    // 1 Lot costs 100 * 65 = 6,500.
    // 2 Lots cost 13,000 (Exceeds budget).
    // Max Lots = 1.
    config.setBudget(10000.0);
    config.setTotalQuantity(100); // Want 100, but only have budget for 1
    config.setInvestMode("fixed");

    SignalPayload entry = createSignal(SignalType.LONG, 100.0, now, niftyId, "NIFTY");
    positionManager.onSignalReceived(new SignalEvent(entry));

    Position pos = positionManager.getActivePosition(niftyId);
    assertThat(pos).isNotNull();
    // BUG: In current Java version, this will be 100.
    // It SHOULD be 1.
    assertThat(pos.getInitialQuantity()).isEqualTo(1);
  }

  @Test
  public void testPyramidTargetPreservation() {
    long niftyId = 99001L;
    Instant now = Instant.now();

    config.setPyramidSteps(List.of(50, 50)); // Two steps of 50% each
    config.setTargetPct(List.of(10.0, 20.0));

    // 1. Initial Entry @ 100 (50 lots)
    SignalPayload entry = createSignal(SignalType.LONG, 100.0, now, niftyId, "NIFTY");
    positionManager.onSignalReceived(new SignalEvent(entry));

    Position pos = positionManager.getActivePosition(niftyId);
    assertThat(pos.getRemainingQuantity()).isEqualTo(50);
    assertThat(pos.getAchievedTargets()).isEqualTo(0);

    // 2. Hit Target 1 @ 110. (Sells 50/3 = 16. Rem: 34)
    Candle tick1 = new Candle();
    tick1.setInstrumentId(niftyId);
    tick1.setClose(111.0);
    tick1.setHigh(111.0);
    tick1.setLow(111.0);
    tick1.setTimestamp(now.plusSeconds(60));
    positionManager.updateRealtimePricing(new MarketTickEvent(tick1, false));

    assertThat(pos.getAchievedTargets()).isEqualTo(1);
    assertThat(pos.getRemainingQuantity()).isEqualTo(34);

    // 3. Pyramid Add @ 115 (Adds 50 lots)
    // Avg Price: (100*34 + 115*50) / 84 = 108.9
    SignalPayload pyramid = createSignal(SignalType.LONG, 115.0, now.plusSeconds(120), niftyId, "NIFTY");
    positionManager.onSignalReceived(new SignalEvent(pyramid));

    // VERIFY: Achieved Targets should STILL be 1!
    assertThat(pos.getAchievedTargets()).isEqualTo(1);
    assertThat(pos.getRemainingQuantity()).isEqualTo(84);
  }

  private SignalPayload createSignal(SignalType type, double price, Instant t, long instId, String sym) {
    return new SignalPayload(type, price, t, instId, sym, sym, 1.0, "reason", "reasonDesc", 0.0, false);
  }
}
