package org.tradebot.logic;

import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;
import org.tradebot.events.MarketTickEvent;
import org.tradebot.models.Candle;
import org.tradebot.services.DataIngestionService;
import org.tradebot.services.PositionManager;

import java.time.Instant;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@QuarkusTest
public class DataIngestionServiceTest {

  @Inject
  DataIngestionService ingestionService;

  @InjectMock
  PositionManager positionManager;

  @InjectMock
  Event<MarketTickEvent> tickEventPublisher;

  @Test
  public void testSpotTickOrchestration() {
    Candle spotTick = new Candle();
    spotTick.setInstrumentId(26000L);
    spotTick.setClose(24000.0);
    spotTick.setTimestamp(Instant.now());

    ingestionService.processRawTick(spotTick, false, true);

    // 1. Removed Drift Check

    // 2. Verify Risk Check called
    verify(positionManager).updateRealtimePricing(any(MarketTickEvent.class));

    // 3. Verify Event Fired
    verify(tickEventPublisher).fire(any(MarketTickEvent.class));
  }

  @Test
  public void testWarmupTickSkipsRiskAndDrift() {
    Candle tick = new Candle();
    tick.setInstrumentId(12345L);
    tick.setClose(100.0);
    tick.setTimestamp(Instant.now());

    ingestionService.processRawTick(tick, true, false);

    // Removed drift check

    // Should NOT check risk
    verify(positionManager, times(0)).updateRealtimePricing(any(MarketTickEvent.class));

    // Should still fire event
    verify(tickEventPublisher).fire(any(MarketTickEvent.class));
  }
}
