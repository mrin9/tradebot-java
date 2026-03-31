package org.tradebot.logic;

import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.tradebot.events.MarketTickEvent;
import org.tradebot.events.ResampledCandleEvent;
import org.tradebot.models.Candle;
import org.tradebot.services.CandleResamplingService;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@QuarkusTest
public class CandleResamplingServiceTest {

  @Inject
  CandleResamplingService resampleService;

  @InjectMock
  Event<ResampledCandleEvent> mockCandlePublisher;

  @BeforeEach
  public void setup() {
    resampleService.setIntervalSeconds(300);
  }

  @Test
  public void testResamplingBasic() {
    // Arrange
    Mockito.reset(mockCandlePublisher);

    // 1-min candle at t=0
    Candle c1 = new Candle(1, Instant.ofEpochSecond(0), 100.0, 105.0, 95.0, 102.0, 10, false);
    resampleService.onMarketTick(new MarketTickEvent(c1, false));

    verify(mockCandlePublisher, times(0)).fire(Mockito.any());

    // 1-min candle at t=60
    Candle c2 = new Candle(1, Instant.ofEpochSecond(60), 102.0, 110.0, 101.0, 108.0, 20, false);
    resampleService.onMarketTick(new MarketTickEvent(c2, false));

    verify(mockCandlePublisher, times(0)).fire(Mockito.any());

    Candle currentCandle = resampleService.getCurrentCandle(1);
    assertThat(currentCandle.getHigh()).isEqualTo(110.0);
    assertThat(currentCandle.getLow()).isEqualTo(95.0);
    assertThat(currentCandle.getVolume()).isEqualTo(30);

    // 1-min candle at t=300 (Next period starts!)
    Candle c3 = new Candle(1, Instant.ofEpochSecond(300), 108.0, 109.0, 107.0, 107.0, 5, false);
    resampleService.onMarketTick(new MarketTickEvent(c3, false));

    ArgumentCaptor<ResampledCandleEvent> eventCaptor = ArgumentCaptor.forClass(ResampledCandleEvent.class);
    verify(mockCandlePublisher, times(1)).fire(eventCaptor.capture());

    Candle closedCandle = eventCaptor.getValue().closedCandle();
    assertThat(closedCandle).isNotNull();
    assertThat(closedCandle.getTimestamp().getEpochSecond()).isEqualTo(0);
    assertThat(closedCandle.getOpen()).isEqualTo(100.0);
    assertThat(closedCandle.getHigh()).isEqualTo(110.0);
    assertThat(closedCandle.getLow()).isEqualTo(95.0);
    assertThat(closedCandle.getClose()).isEqualTo(108.0);
    assertThat(closedCandle.getVolume()).isEqualTo(30);
    assertThat(closedCandle.isFinal()).isTrue();

    Candle newCurrent = resampleService.getCurrentCandle(1);
    assertThat(newCurrent.getTimestamp().getEpochSecond()).isEqualTo(300);
    assertThat(newCurrent.getOpen()).isEqualTo(108.0);
  }

  @Test
  public void testDynamicIntervalChange() {
    // Start with 1 minute (60s)
    resampleService.setIntervalSeconds(60);
    Mockito.reset(mockCandlePublisher);

    // Tick at t=0
    resampleService.onMarketTick(new MarketTickEvent(new Candle(1, Instant.ofEpochSecond(0), 100.0, 105.0, 95.0, 100.0, 10, false), false));
    // Tick at t=60 (Closes first 1m candle)
    resampleService.onMarketTick(new MarketTickEvent(new Candle(1, Instant.ofEpochSecond(60), 101.0, 106.0, 96.0, 101.0, 10, false), false));

    verify(mockCandlePublisher, times(1)).fire(Mockito.any());

    // Change to 5 minutes (300s)
    resampleService.setIntervalSeconds(300);
    Mockito.reset(mockCandlePublisher);

    // Tick at t=120
    resampleService.onMarketTick(new MarketTickEvent(new Candle(1, Instant.ofEpochSecond(120), 102.0, 107.0, 97.0, 102.0, 10, false), false));
    verify(mockCandlePublisher, times(0)).fire(Mockito.any());

    // Tick at t=360 (Closes 5m candle from t=60 to t=360)
    // Note: bucket for t=60 is [60, 360]?
    // No, bucket for 60 at 300s is 0.
    // Wait! resampleService logic: bucketStart = (ts / interval) * interval.
    // If interval=300, 60/300 = 0. So bucket is 0.
    // Next bucket is 300.
    resampleService.onMarketTick(new MarketTickEvent(new Candle(1, Instant.ofEpochSecond(360), 103.0, 108.0, 98.0, 103.0, 10, false), false));
    verify(mockCandlePublisher, times(1)).fire(Mockito.any());
  }

  @Test
  public void testZeroVolumeTickIgnored() {
    Mockito.reset(mockCandlePublisher);

    // 0-volume tick for non-SPOT instrument (ID 1)
    Candle zeroTick = new Candle(1, Instant.ofEpochSecond(0), 100.0, 100.0, 100.0, 100.0, 0, false);
    resampleService.onMarketTick(new MarketTickEvent(zeroTick, false));

    // Verify currentCandles does not contain a bucket for instrument 1
    assertThat(resampleService.getCurrentCandle(1)).isNull();
    verify(mockCandlePublisher, times(0)).fire(Mockito.any());

    // Now send a valid tick with volume
    Candle validTick = new Candle(1, Instant.ofEpochSecond(10), 100.0, 105.0, 95.0, 102.0, 10, false);
    resampleService.onMarketTick(new MarketTickEvent(validTick, false));

    assertThat(resampleService.getCurrentCandle(1)).isNotNull();
    assertThat(resampleService.getCurrentCandle(1).getVolume()).isEqualTo(10);
  }

  @Test
  public void testZeroVolumeTickAllowedForNifty() {
    Mockito.reset(mockCandlePublisher);

    // 0-volume tick for NIFTY instrument (ID 26000)
    Candle zeroTick = new Candle(26000, Instant.ofEpochSecond(0), 100.0, 100.0, 100.0, 100.0, 0, false);
    resampleService.onMarketTick(new MarketTickEvent(zeroTick, false));

    // Verify currentCandles CONTAINS a bucket for NIFTY even if volume is 0
    assertThat(resampleService.getCurrentCandle(26000)).isNotNull();
    assertThat(resampleService.getCurrentCandle(26000).getOpen()).isEqualTo(100.0);
  }
}
