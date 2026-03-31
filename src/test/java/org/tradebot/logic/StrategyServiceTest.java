package org.tradebot.logic;

import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.tradebot.core.config.MarketConstants;
import org.tradebot.events.IndicatorsUpdatedEvent;
import org.tradebot.events.SignalEvent;
import org.tradebot.models.Instrument;
import org.tradebot.models.Position;
import org.tradebot.models.SignalPayload;
import org.tradebot.models.enums.SignalType;
import org.tradebot.services.ContractDiscoveryService;
import org.tradebot.services.PositionManager;
import org.tradebot.services.StrategyService;

import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@QuarkusTest
public class StrategyServiceTest {

  @Inject
  StrategyService strategyService;

  @InjectMock
  Event<SignalEvent> mockSignalPublisher;

  @InjectMock
  PositionManager mockPositionManager;

  @InjectMock
  ContractDiscoveryService discoveryService;

  @InjectMock
  MarketConstants constants;

  private Instrument mockCe;
  private Instrument mockPe;

  @BeforeEach
  public void setup() {
    Mockito.reset(mockSignalPublisher, mockPositionManager, discoveryService);
    strategyService.setStrategy("triple-confirmation");
    strategyService.setSessionEnv("NIFTY", "OPTIDX", LocalDate.now());
    strategyService.setSpotInstrumentId(26000L);

    // Default: No position
    when(mockPositionManager.getActivePosition(anyLong())).thenReturn(null);

    when(constants.getNiftyStrikeStep()).thenReturn(100);
    when(discoveryService.getAtmStrike(anyDouble(), anyInt())).thenReturn(24000.0);

    mockCe = new Instrument();
    mockCe.setId(1L);
    mockCe.setSymbol("NIFTY CE");
    mockPe = new Instrument();
    mockPe.setId(2L);
    mockPe.setSymbol("NIFTY PE");
    when(discoveryService.resolveOptionContract(anyDouble(), eq(true), anyString(), anyString(), any())).thenReturn(mockCe);
    when(discoveryService.resolveOptionContract(anyDouble(), eq(false), anyString(), anyString(), any())).thenReturn(mockPe);
    when(discoveryService.resolveOptionContractWithFallback(anyDouble(), eq(true), anyString(), anyString(), any(), anyDouble())).thenReturn(mockCe);
    when(discoveryService.resolveOptionContractWithFallback(anyDouble(), eq(false), anyString(), anyString(), any(), anyDouble())).thenReturn(mockPe);
  }

  @Test
  public void testIndicatorMappingLongBias() {
    // Send CE Indicators
    Map<String, Object> ceMap = new HashMap<>();
    ceMap.put("ema-5", 130.0);
    ceMap.put("ema-21", 120.0);
    Instant afternoon = Instant.parse("2026-03-20T06:30:00Z"); // 12:00 IST
    strategyService.onIndicatorsUpdated(new IndicatorsUpdatedEvent(1L, ceMap, afternoon)); // CE = 1L

    // Send PE Indicators
    Map<String, Object> peMap = new HashMap<>();
    peMap.put("ema-5", 40.0);
    peMap.put("ema-21", 60.0);
    strategyService.onIndicatorsUpdated(new IndicatorsUpdatedEvent(2L, peMap, afternoon)); // PE = 2L

    // Send SPOT Indicators (Triggers Strategy)
    Map<String, Object> spotMap = new HashMap<>();
    spotMap.put("price", 24000.0);
    strategyService.onIndicatorsUpdated(new IndicatorsUpdatedEvent(26000L, spotMap, afternoon));

    // Test Mapping (Since no position, defaults to LONG bias, so CE = Active)
    Map<String, Object> mapped = strategyService.buildMappedIndicators(mockCe, mockPe);

    assertThat(mapped).containsEntry("active-ema-5", 130.0);
    assertThat(mapped).containsEntry("inverse-ema-5", 40.0);
    assertThat(mapped).containsEntry("nifty-price", 24000.0);

    // Assert that trade- indicators are NOT present when no position exists
    assertThat(mapped.keySet().stream().anyMatch(k -> k.startsWith("trade-"))).isFalse();
  }

  @Test
  public void testIndicatorMappingWithActivePosition() {
    // Mock Active Position (CE)
    Position pos = new Position();
    pos.setInstrumentId(1L); // CE
    pos.setIntent(SignalType.LONG);
    when(mockPositionManager.getCurrentPosition()).thenReturn(pos);

    // Send CE Indicators
    Map<String, Object> ceMap = new HashMap<>();
    ceMap.put("ema-5", 150.0);
    Instant afternoon = Instant.parse("2026-03-20T06:30:00Z");
    strategyService.onIndicatorsUpdated(new IndicatorsUpdatedEvent(1L, ceMap, afternoon));

    // Test Mapping
    Map<String, Object> mapped = strategyService.buildMappedIndicators(mockCe, mockPe);

    assertThat(mapped).containsEntry("trade-ema-5", 150.0);
  }

  @Test
  public void testTripleConfirmationLongSignal() {
    // Mock Setup: Nifty Up, PE Down, CE Crossover
    Instant afternoon = Instant.parse("2026-03-20T06:30:00Z"); // 12:00 IST

    // 1. Nifty Spot
    Map<String, Object> spot = new HashMap<>();
    spot.put("ema-5", 24100.0);
    spot.put("ema-21", 24000.0); // Trend Up
    spot.put("price", 24100.0);
    strategyService.onIndicatorsUpdated(new IndicatorsUpdatedEvent(26000L, spot, afternoon));

    // 2. PE Option
    Map<String, Object> pe = new HashMap<>();
    pe.put("ema-5", 80.0);
    pe.put("ema-5-prev", 90.0);
    pe.put("ema-21", 100.0);
    pe.put("ema-21-prev", 100.0);
    strategyService.onIndicatorsUpdated(new IndicatorsUpdatedEvent(2L, pe, afternoon));

    // 3. CE Option (Crossover)
    Map<String, Object> ce = new HashMap<>();
    ce.put("ema-5", 120.0);
    ce.put("ema-5-prev", 90.0);
    ce.put("ema-21", 100.0);
    ce.put("ema-21-prev", 110.0); // Prev Fast (90) < Prev Slow (110)
    strategyService.onIndicatorsUpdated(new IndicatorsUpdatedEvent(1L, ce, afternoon));

    // Re-trigger Spot to evaluate
    strategyService.onIndicatorsUpdated(new IndicatorsUpdatedEvent(26000L, spot, afternoon));

    // Validate event was fired
    ArgumentCaptor<SignalEvent> captor = ArgumentCaptor.forClass(SignalEvent.class);
    verify(mockSignalPublisher, atLeastOnce()).fire(captor.capture());

    SignalPayload payload = captor.getValue().payload();
    assertThat(payload.signal()).isEqualTo(SignalType.LONG);
    assertThat(payload.reason()).contains("triple-confirmation Entry");
  }

  @Test
  public void testOptionPriceUsage() {
    // 1. Setup Indicators with CE price
    Instant afternoon = Instant.parse("2026-03-20T06:30:00Z"); // 12:00 IST

    Map<String, Object> ceMap = new HashMap<>();
    ceMap.put("price", 250.0);
    ceMap.put("ema-5", 250.0);
    ceMap.put("ema-21", 240.0);
    ceMap.put("ema-5-prev", 230.0);
    ceMap.put("ema-21-prev", 240.0);
    strategyService.onIndicatorsUpdated(new IndicatorsUpdatedEvent(1L, ceMap, afternoon));

    // 2. Setup PE indicators
    Map<String, Object> peMap = new HashMap<>();
    peMap.put("price", 50.0);
    peMap.put("ema-5", 50.0);
    peMap.put("ema-5-prev", 55.0);
    peMap.put("ema-21", 60.0);
    peMap.put("ema-21-prev", 60.0);
    strategyService.onIndicatorsUpdated(new IndicatorsUpdatedEvent(2L, peMap, afternoon));

    // 3. Setup SPOT indicators (Trend UP)
    Map<String, Object> spotMap = new HashMap<>();
    spotMap.put("price", 24000.0);
    spotMap.put("ema-5", 24100.0);
    spotMap.put("ema-21", 24000.0);
    strategyService.onIndicatorsUpdated(new IndicatorsUpdatedEvent(26000L, spotMap, afternoon));

    // 4. Trigger evaluation
    strategyService.onIndicatorsUpdated(new IndicatorsUpdatedEvent(26000L, spotMap, afternoon));

    ArgumentCaptor<SignalEvent> captor = ArgumentCaptor.forClass(SignalEvent.class);
    verify(mockSignalPublisher, atLeastOnce()).fire(captor.capture());

    SignalPayload payload = captor.getValue().payload();
    assertThat(payload.price()).isEqualTo(250.0); // Should be CE price, not Spot (24000)
  }

  @Test
  public void testEvaluateStrategyNpeRegression() {
    // Regression test for fixed NPE where latestCandle had no timestamp/price
    Map<String, Object> minimalSpot = new HashMap<>();
    minimalSpot.put("price", 24000.0);
    Instant afternoon = Instant.parse("2026-03-20T06:30:00Z");

    // Should NOT throw NPE even if indicators are scarce
    strategyService.onIndicatorsUpdated(new IndicatorsUpdatedEvent(26000L, minimalSpot, afternoon));

    verify(mockSignalPublisher, never()).fire(any());
  }

  @Test
  public void testWarmupGuard() {
    // Ensure NO signals are fired during warmup phase
    Map<String, Object> spot = new HashMap<>();
    spot.put("price", 24000.0);
    spot.put("ema-5", 24100.0);
    spot.put("ema-21", 24000.0);
    Instant afternoon = Instant.parse("2026-03-20T06:30:00Z");

    // isWarmupPhase = true
    strategyService.onIndicatorsUpdated(new IndicatorsUpdatedEvent(26000L, spot, afternoon, true));

    verify(mockSignalPublisher, never()).fire(any());
  }

  @Test
  public void testTradeStartTimeGuardIntegrated() {
    // Mock Setup for a potential LONG signal
    Map<String, Object> spot = new HashMap<>();
    spot.put("price", 24000.0);
    spot.put("ema-5", 24100.0);
    spot.put("ema-21", 24000.0);

    // Morning timestamp (09:15 IST)
    Instant morning = Instant.parse("2026-03-20T03:45:00Z");

    // This signal SHOULD be blocked by the TripleConfirmationStrategy's internal guard
    strategyService.onIndicatorsUpdated(new IndicatorsUpdatedEvent(26000L, spot, morning));

    verify(mockSignalPublisher, never()).fire(any());
  }

  @Test
  public void testMissingStrategyHandling() {
    strategyService.setStrategy("non-existent-strategy");

    Map<String, Object> spot = new HashMap<>();
    spot.put("price", 24000.0);
    Instant afternoon = Instant.parse("2026-03-20T06:30:00Z");

    // Should NOT crash
    strategyService.onIndicatorsUpdated(new IndicatorsUpdatedEvent(26000L, spot, afternoon));

    verify(mockSignalPublisher, never()).fire(any());
  }
}
