package org.tradebot.logic;

import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.tradebot.core.TradeFlowManager;
import org.tradebot.core.config.MarketConstants;
import org.tradebot.events.MarketTickEvent;
import org.tradebot.models.Candle;
import org.tradebot.models.Instrument;
import org.tradebot.models.StrategyConfig;
import org.tradebot.repository.StrategyConfigRepository;
import org.tradebot.services.ContractDiscoveryService;
import org.tradebot.services.StrategyService;
import org.tradebot.services.WarmupService;
import org.tradebot.xts.XtsApi;
import org.tradebot.xts.XtsSessionManager;

import java.time.Instant;
import java.util.List;

import static org.mockito.Mockito.*;

@QuarkusTest
public class TradeFlowManagerTest {

  @Inject
  TradeFlowManager orchestrator;

  @InjectMock
  XtsSessionManager sessionManager;

  @InjectMock
  ContractDiscoveryService discoveryService;

  @InjectMock
  WarmupService warmupService;

  @InjectMock
  StrategyService strategyService;

  @InjectMock
  StrategyConfigRepository strategyConfigRepository;

  @Inject
  MarketConstants constants;

  @BeforeEach
  public void setup() {
    orchestrator.resetSession();
    Mockito.reset(sessionManager, discoveryService, warmupService, strategyService, strategyConfigRepository);
  }

  @Test
  public void testSessionInitializationOnFirstTick() {
    // Arrange
    Instant now = Instant.now();
    Candle tick = new Candle();
    tick.setInstrumentId(constants.getNiftyInstrumentId()); // NIFTY SPOT
    tick.setClose(25000.0);
    tick.setTimestamp(now);

    // Mock XtsApi and stub SessionManager
    XtsApi xtsApi = mock(XtsApi.class);
    when(sessionManager.getMarketClient()).thenReturn(xtsApi);

    // Mock discovery service to return some instruments
    Instrument ce = new Instrument();
    ce.setId(1L);
    ce.setSymbol("NIFTY CE");
    Instrument pe = new Instrument();
    pe.setId(2L);
    pe.setSymbol("NIFTY PE");

    when(discoveryService.getAtmStrike(anyDouble(), anyInt())).thenReturn(25000.0);
    when(discoveryService.getDailyGridIds(anyDouble(), anyString(), anyString(), any())).thenReturn(List.of(1L, 2L, constants.getNiftyInstrumentId()));

    // Mock Strategy Config
    StrategyConfig config = new StrategyConfig("tripleconfirmation", "Triple Confirmation", 60, List.of());
    when(strategyConfigRepository.findByStrategyId(anyString())).thenReturn(config);

    // Act
    orchestrator.onMarketTick(new MarketTickEvent(tick, false));

    // Assert
    // 1. Should initialize strategy
    verify(strategyService, times(1)).setStrategy(anyString());

    // 2. Should trigger warmup for all 3 instruments (overloaded runWarmup)
    verify(warmupService, atLeast(3)).runWarmup(anyLong(), anyBoolean(), any(), anyInt());

    // 3. Should check for drift initially (indirectly via initializeSession -> resolveOptionContract)
    // Note: DriftManager.checkDrift is not explicitly called in initializeSession,
    // but it is called in onMarketTick AFTER initialization if initialized.
  }
}
