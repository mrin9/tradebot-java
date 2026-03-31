package org.tradebot.logic;

import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.ta4j.core.BarSeries;
import org.ta4j.core.BaseBarSeries;
import org.tradebot.events.IndicatorsUpdatedEvent;
import org.tradebot.events.ResampledCandleEvent;
import org.tradebot.models.Candle;
import org.tradebot.models.StrategyConfig;
import org.tradebot.services.IndicatorService;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@QuarkusTest
public class IndicatorServiceTest {

  @Inject
  IndicatorService indicatorService;

  @InjectMock
  Event<IndicatorsUpdatedEvent> mockIndicatorsPublisher;

  @Test
  @SuppressWarnings("unchecked")
  public void testIndicatorsRecomputedOnCandleClose() {
    // Arrange
    Mockito.reset(mockIndicatorsPublisher);

    var indicators = List.of(
      new StrategyConfig.IndicatorDef("EMA", "ema-5", "SPOT", Map.of("period", 5, "price_field", "close")),
      new StrategyConfig.IndicatorDef("EMA", "ema-21", "SPOT", Map.of("period", 21, "price_field", "close")),
      new StrategyConfig.IndicatorDef("RSI", "rsi-14", "SPOT", Map.of("period", 14, "price_field", "close"))
    );

    StrategyConfig config = new StrategyConfig(
      "triple-confirmation", "Triple Confirmation Strategy", 60, indicators
    );

    indicatorService.setConfig(config);

    // Feed 20 candles exactly like the Python test_calculator_standalone_logic
    for (int i = 1; i <= 20; i++) {
      Candle closedCandle = new Candle();
      closedCandle.setInstrumentId(26000);
      closedCandle.setTimestamp(Instant.ofEpochSecond(1000 + (long) i * 60));
      closedCandle.setClose(i * 10.0); // 10, 20, 30 ... 200

      ResampledCandleEvent candleEvent = new ResampledCandleEvent(closedCandle);
      indicatorService.onResampledCandle(candleEvent);
    }

    // We fired 20 events. Let's capture the last one.
    ArgumentCaptor<IndicatorsUpdatedEvent> eventCaptor = ArgumentCaptor.forClass(IndicatorsUpdatedEvent.class);
    verify(mockIndicatorsPublisher, times(20)).fire(eventCaptor.capture());

    IndicatorsUpdatedEvent lastEvent = eventCaptor.getValue();
    Map<String, Object> results = lastEvent.latestIndicators();

    assertThat(results).containsKey("ema-5");

    double ema5 = (double) results.get("ema-5");
    assertThat(ema5).isGreaterThan(0);

    // EMA of 10,20...200 (span 5) should be ~180. Verify the bounds matching the Python test.
    assertThat(ema5).isBetween(170.0, 190.0);

    assertThat(results).containsKey("ema-5-prev");
    assertThat(results).containsKey("price");
    assertThat((double) results.get("price")).isEqualTo(200.0);

    assertThat(results).containsKey("rsi-14");
    double rsi14 = (double) results.get("rsi-14");
    // For a constantly increasing series, RSI should be 100 or very high
    // ...
    assertThat(rsi14).isGreaterThan(90.0);
  }

  @Test
  public void testIndicatorParsing() {
    BarSeries series = new BaseBarSeries();
    ZoneId zoneId = ZoneId.of("UTC");
    for (int i = 0; i < 50; i++) {
      series.addBar(ZonedDateTime.ofInstant(Instant.now().plusSeconds(i * 60), zoneId),
        100.0 + i, 105.0 + i, 95.0 + i, 102.0 + i, 1000);
    }

    var indicators = List.of(
      createDef("ema-5", "ema"),
      createDef("rsi-14", "rsi"),
      createDef("macd-12-26-9", "macd"),
      createDef("bbands-20-2", "bbands"),
      createDef("supertrend-10-3", "supertrend"),
      createDef("vwap-14", "vwap"),
      createDef("obv", "obv")
    );

    StrategyConfig config = new StrategyConfig("test-parsing", "Parsing Test", 60, indicators);

    Map<String, Object> results = indicatorService.calculateIndicators(series, config);

    assertThat(results.get("ema-5")).isNotNull();
    assertThat(results.get("rsi-14")).isNotNull();
    assertThat(results.get("macd-12-26-9")).isNotNull();
    assertThat(results.get("macd-12-26-9-signal")).isNotNull();
    assertThat(results.get("bbands-20-2-upper")).isNotNull();
    assertThat(results.get("supertrend-10-3-upper")).isNotNull();
    assertThat(results.get("vwap-14")).isNotNull();
    assertThat(results.get("obv")).isNotNull();
  }

  @Test
  public void testResampling() {
    List<Candle> candles = new ArrayList<>();
    Instant base = Instant.parse("2026-03-19T10:00:00Z");
    for (int i = 0; i < 15; i++) {
      Candle c = new Candle();
      c.setTimestamp(base.plusSeconds(i * 60)); // 1-minute intervals
      c.setOpen(100.0);
      c.setHigh(110.0);
      c.setLow(90.0);
      c.setClose(105.0);
      c.setVolume(100);
      candles.add(c);
    }

    // Resample to 5 minutes
    List<Candle> resampled = indicatorService.resample(candles, 300);

    assertThat(resampled).hasSize(3);
    assertThat(resampled.getFirst().getTimestamp()).isEqualTo(base.plusSeconds(300));
  }

  @Test
  public void testTemporalSorting() {
    StrategyConfig config = new StrategyConfig(
      "test-sort", "Sort Test", 60, List.of(createDef("ema-5", "ema"))
    );

    List<Candle> scrambled = new ArrayList<>();
    Instant t1 = Instant.parse("2026-03-19T10:00:00Z");
    Instant t2 = Instant.parse("2026-03-19T10:01:00Z");
    Instant t3 = Instant.parse("2026-03-19T10:02:00Z");

    scrambled.add(createCandle(t3, 102));
    scrambled.add(createCandle(t1, 100));
    scrambled.add(createCandle(t2, 101));

    Map<String, Object> results = indicatorService.calculateIndicators(1L, scrambled, config);

    assertThat(results.get("ema-5")).isNotNull();
    assertThat((Double) results.get("price")).isEqualTo(102.0);
  }

  private StrategyConfig.IndicatorDef createDef(String shorthand, String type) {
    return new StrategyConfig.IndicatorDef(type, shorthand, "SPOT", Map.of());
  }

  private Candle createCandle(Instant t, double close) {
    Candle c = new Candle();
    c.setTimestamp(t);
    c.setOpen(close);
    c.setHigh(close);
    c.setLow(close);
    c.setClose(close);
    c.setVolume(100);
    return c;
  }
}
