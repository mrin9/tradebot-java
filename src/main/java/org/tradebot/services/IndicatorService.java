package org.tradebot.services;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.jboss.logging.Logger;
import org.ta4j.core.BarSeries;
import org.ta4j.core.BaseBarSeriesBuilder;
import org.ta4j.core.indicators.ATRIndicator;
import org.ta4j.core.indicators.EMAIndicator;
import org.ta4j.core.indicators.MACDIndicator;
import org.ta4j.core.indicators.RSIIndicator;
import org.ta4j.core.indicators.SMAIndicator;
import org.ta4j.core.indicators.bollinger.BollingerBandsLowerIndicator;
import org.ta4j.core.indicators.bollinger.BollingerBandsMiddleIndicator;
import org.ta4j.core.indicators.bollinger.BollingerBandsUpperIndicator;
import org.ta4j.core.indicators.helpers.ClosePriceIndicator;
import org.ta4j.core.indicators.helpers.MedianPriceIndicator;
import org.ta4j.core.indicators.statistics.StandardDeviationIndicator;
import org.ta4j.core.indicators.volume.OnBalanceVolumeIndicator;
import org.ta4j.core.indicators.volume.VWAPIndicator;
import org.ta4j.core.num.Num;
import org.tradebot.core.config.MarketConstants;
import org.tradebot.core.config.TradeConfig;
import org.tradebot.events.IndicatorsUpdatedEvent;
import org.tradebot.events.ResampledCandleEvent;
import org.tradebot.models.Candle;
import org.tradebot.models.StrategyConfig;

/**
 * Calculates rolling technical indicators using the ta4j library.
 * Now refactored to support dynamic indicator requests from StrategyConfig.
 */
@ApplicationScoped
public class IndicatorService {

  private static final Logger LOG = Logger.getLogger(IndicatorService.class);
  private final Map<Long, Deque<Candle>> instrumentCandles = new ConcurrentHashMap<>();
  private final Set<String> warnedIndicators = ConcurrentHashMap.newKeySet();
  @Inject
  Event<IndicatorsUpdatedEvent> indicatorsPublisher;
  @Inject
  TradeConfig tradeConfig;
  @Inject
  MarketConstants constants;
  private StrategyConfig currentConfig;

  public void setConfig(StrategyConfig config) {
    this.currentConfig = config;
  }

  public void onResampledCandle(@Observes ResampledCandleEvent candleEvent) {
    Candle closedCandle = candleEvent.closedCandle();
    long instrumentId = closedCandle.getInstrumentId();

    Deque<Candle> candleHistory = instrumentCandles.computeIfAbsent(instrumentId, k -> new ArrayDeque<>());

    if (!candleHistory.isEmpty() && candleHistory.getLast().getTimestamp().equals(closedCandle.getTimestamp())) {
      return;
    }

    if (candleHistory.size() >= constants.getWarmupCandles()) {
      candleHistory.removeFirst();
    }
    candleHistory.addLast(closedCandle);

    List<String> warnings = new ArrayList<>();
    Map<String, Object> indicatorResults = calculateIndicators(instrumentId, candleHistory, currentConfig, warnings);

    if (!warnings.isEmpty() && tradeConfig != null && tradeConfig.isVerbose()) {
      String logMsg = "⚠️ Low history | " + instrumentId + " | "
        + String.join(" | ", warnings);
      LOG.info(logMsg);
    }

    indicatorsPublisher.fire(new IndicatorsUpdatedEvent(instrumentId, indicatorResults, closedCandle.getTimestamp(), candleEvent.warmupPhase()));
  }

  public Map<String, Object> calculateIndicators(long instrumentId, Collection<Candle> window, StrategyConfig config) {
    return calculateIndicators(instrumentId, window, config, null);
  }

  public Map<String, Object> calculateIndicators(long instrumentId, Collection<Candle> window, StrategyConfig config, List<String> warnings) {
    if (window.isEmpty() || config == null) {
      return new HashMap<>();
    }

    BarSeries series = new BaseBarSeriesBuilder().withName(String.valueOf(instrumentId)).build();

    long intervalSec = config.timeframeSeconds();
    if (intervalSec <= 0) {
      intervalSec = 60; // Default to 1m if not set

      // Ensure window is sorted by timestamp and resample to consistent timeframe
    }
    List<Candle> sortedCandles = window.stream()
      .sorted(Comparator.comparing(Candle::getTimestamp))
      .toList();
    List<Candle> resampledCandles = resample(sortedCandles, intervalSec);

    for (Candle candle : resampledCandles) {
      ZonedDateTime zonedDateTime = ZonedDateTime.ofInstant(candle.getTimestamp(), ZoneId.of(constants.getTimezone()));
      try {
        series.addBar(Duration.ofSeconds(intervalSec), zonedDateTime,
          candle.getOpen(), candle.getHigh(), candle.getLow(), candle.getClose(), candle.getVolume());
      } catch (IllegalArgumentException e) {
        LOG.errorf("❌ FAILED to add bar to series for instrument %d: end time %s. Series end time: %s",
          instrumentId, zonedDateTime, series.getBarCount() == 0 ? "EMPTY" : series.getLastBar().getEndTime());
      }
    }

    return calculateIndicators(series, config, instrumentId, warnings);
  }

  public List<Candle> resample(List<Candle> window, long intervalSec) {
    List<Candle> result = new ArrayList<>();
    Candle current = null;
    long currentPeriodEnd = -1;

    for (Candle candle : window) {
      // Ghost Candle Fix: Skip 0-volume candles for non-SPOT instruments
      if (candle.getVolume() == 0 && candle.getInstrumentId() != constants.getNiftyInstrumentId()) {
        continue;
      }

      long ts = candle.getTimestamp().getEpochSecond();
      // Start of the resampling bucket
      long bucketStart = (ts / intervalSec) * intervalSec;

      if (current == null || bucketStart != currentPeriodEnd) {
        if (current != null) {
          result.add(current);
        }
        current = new Candle();
        current.setInstrumentId(candle.getInstrumentId());
        current.setTimestamp(Instant.ofEpochSecond(bucketStart + intervalSec));
        current.setOpen(candle.getOpen());
        current.setHigh(candle.getHigh());
        current.setLow(candle.getLow());
        current.setClose(candle.getClose());
        current.setVolume(candle.getVolume());
        currentPeriodEnd = bucketStart;
      } else {
        current.setHigh(Math.max(current.getHigh(), candle.getHigh()));
        current.setLow(Math.min(current.getLow(), candle.getLow()));
        current.setClose(candle.getClose());
        current.setVolume(current.getVolume() + candle.getVolume());
      }
    }
    if (current != null) {
      result.add(current);
    }
    return result;
  }

  public Map<String, Object> calculateIndicators(BarSeries series, StrategyConfig config) {
    return calculateIndicators(series, config, -1L, null);
  }

  public Map<String, Object> calculateIndicators(BarSeries series, StrategyConfig config, long instrumentId) {
    return calculateIndicators(series, config, instrumentId, null);
  }

  public Map<String, Object> calculateIndicators(BarSeries series, StrategyConfig config, long instrumentId, List<String> warnings) {
    Map<String, Object> results = new HashMap<>();
    if (series.getBarCount() == 0 || config == null) {
      return results;
    }

    int endIndex = series.getEndIndex();
    ClosePriceIndicator closePrice = new ClosePriceIndicator(series);

    // Always include price
    results.put("price", closePrice.getValue(endIndex).doubleValue());
    if (endIndex >= 1) {
      results.put("price-prev", closePrice.getValue(endIndex - 1).doubleValue());
    }

    // Dynamically calculate indicators from config
    for (StrategyConfig.IndicatorDef def : config.indicators()) {
      String shorthand = def.indicator();
      if (shorthand == null) {
        continue;
      }

      calculateSpecificIndicator(shorthand, def, series, closePrice, endIndex, results, instrumentId, warnings);
    }

    return results;
  }

  private void calculateSpecificIndicator(String shorthand, StrategyConfig.IndicatorDef def,
                                          BarSeries series, ClosePriceIndicator closePrice, int endIndex,
                                          Map<String, Object> results, long instrumentId, List<String> warningList) {
    try {
      String type = def.type().toLowerCase();
      Map<String, Object> params = def.params();
      if (params == null) {
        params = new HashMap<>();
      }
      int barCount = endIndex + 1;

      switch (type) {
        case "ema" -> {
          int period = resolveIntParam(shorthand, params, "period", 1, 14);

          // Stability Guard: 3.5x rule
          if (barCount < period * 3.5 && tradeConfig != null && tradeConfig.isVerbose()) {
            String warningKey = instrumentId + "-EMA-" + period;
            if (warnedIndicators.add(warningKey)) {
              if (warningList != null) {
                warningList.add(String.format("EMA-%d needs ~%d", period, (int) (period * 3.5)));
              } else {
                LOG.infof("⚠️ Low history for EMA-%d on instrument %d. Have %d bars, need ~%d for stabilization.",
                  period, instrumentId, barCount, (int) (period * 3.5));
              }
            }
          }

          EMAIndicator ema = new EMAIndicator(closePrice, period);
          results.put(shorthand, ema.getValue(endIndex).doubleValue());
          if (endIndex >= 1) {
            results.put(shorthand + "-prev", ema.getValue(endIndex - 1).doubleValue());
          }
        }
        case "sma" -> {
          int period = resolveIntParam(shorthand, params, "period", 1, 14);
          SMAIndicator sma = new SMAIndicator(closePrice, period);
          results.put(shorthand, sma.getValue(endIndex).doubleValue());
          if (endIndex >= 1) {
            results.put(shorthand + "-prev", sma.getValue(endIndex - 1).doubleValue());
          }
        }
        case "rsi" -> {
          int period = resolveIntParam(shorthand, params, "period", 1, 14);
          RSIIndicator rsi = new RSIIndicator(closePrice, period);
          results.put(shorthand, rsi.getValue(endIndex).doubleValue());
          if (endIndex >= 1) {
            results.put(shorthand + "-prev", rsi.getValue(endIndex - 1).doubleValue());
          }
        }
        case "atr" -> {
          int period = resolveIntParam(shorthand, params, "period", 1, 14);
          ATRIndicator atr = new ATRIndicator(series, period);
          results.put(shorthand, atr.getValue(endIndex).doubleValue());
          if (endIndex >= 1) {
            results.put(shorthand + "-prev", atr.getValue(endIndex - 1).doubleValue());
          }
        }
        case "macd" -> {
          int fast = resolveIntParam(shorthand, params, "fast", 1, 12);
          int slow = resolveIntParam(shorthand, params, "slow", 2, 26);
          int signal = resolveIntParam(shorthand, params, "signal", 3, 9);
          MACDIndicator macd = new MACDIndicator(closePrice, fast, slow);
          EMAIndicator signalLine = new EMAIndicator(macd, signal);
          results.put(shorthand, macd.getValue(endIndex).doubleValue());
          results.put(shorthand + "-signal", signalLine.getValue(endIndex).doubleValue());
          if (endIndex >= 1) {
            results.put(shorthand + "-prev", macd.getValue(endIndex - 1).doubleValue());
            results.put(shorthand + "-signal-prev", signalLine.getValue(endIndex - 1).doubleValue());
          }
        }
        case "bbands" -> {
          int period = resolveIntParam(shorthand, params, "period", 1, 20);
          double deviation = resolveDoubleParam(shorthand, params, "deviation", 2, 2.0);
          StandardDeviationIndicator standardDeviation = new StandardDeviationIndicator(closePrice, period);
          BollingerBandsMiddleIndicator middle = new BollingerBandsMiddleIndicator(new SMAIndicator(closePrice, period));
          Num k = series.numOf(deviation);
          BollingerBandsUpperIndicator upper = new BollingerBandsUpperIndicator(middle, standardDeviation, k);
          BollingerBandsLowerIndicator lower = new BollingerBandsLowerIndicator(middle, standardDeviation, k);
          results.put(shorthand + "-upper", upper.getValue(endIndex).doubleValue());
          results.put(shorthand + "-lower", lower.getValue(endIndex).doubleValue());
          results.put(shorthand + "-middle", middle.getValue(endIndex).doubleValue());
          if (endIndex >= 1) {
            results.put(shorthand + "-upper-prev", upper.getValue(endIndex - 1).doubleValue());
            results.put(shorthand + "-lower-prev", lower.getValue(endIndex - 1).doubleValue());
            results.put(shorthand + "-middle-prev", middle.getValue(endIndex - 1).doubleValue());
          }
        }
        case "supertrend" -> {
          int period = resolveIntParam(shorthand, params, "period", 1, 10);
          double multiplier = resolveDoubleParam(shorthand, params, "multiplier", 2, 3.0);
          ATRIndicator atr = new ATRIndicator(series, period);
          MedianPriceIndicator median = new MedianPriceIndicator(series);
          double atrVal = atr.getValue(endIndex).doubleValue();
          double medianVal = median.getValue(endIndex).doubleValue();
          results.put(shorthand + "-upper", medianVal + (multiplier * atrVal));
          results.put(shorthand + "-lower", medianVal - (multiplier * atrVal));
          if (endIndex >= 1) {
            double atrPrev = atr.getValue(endIndex - 1).doubleValue();
            double medianPrev = median.getValue(endIndex - 1).doubleValue();
            results.put(shorthand + "-upper-prev", medianPrev + (multiplier * atrPrev));
            results.put(shorthand + "-lower-prev", medianPrev - (multiplier * atrPrev));
          }
        }
        case "vwap" -> {
          int period = resolveIntParam(shorthand, params, "period", 1, 14);
          VWAPIndicator vwap = new VWAPIndicator(series, period);
          results.put(shorthand, vwap.getValue(endIndex).doubleValue());
          if (endIndex >= 1) {
            results.put(shorthand + "-prev", vwap.getValue(endIndex - 1).doubleValue());
          }
        }
        case "obv" -> {
          OnBalanceVolumeIndicator obv = new OnBalanceVolumeIndicator(series);
          results.put(shorthand, obv.getValue(endIndex).doubleValue());
          if (endIndex >= 1) {
            results.put(shorthand + "-prev", obv.getValue(endIndex - 1).doubleValue());
          }
        }
        // Add more types as needed
        default -> {
          // Unknown indicator type - already handled by warnings if needed
        }
      }
    } catch (Exception e) {
      LOG.error("Error calculating indicator " + shorthand, e);
    }
  }

  /**
   * Resolves an integer parameter from the params map first, then falls back to
   * parsing the shorthand string at the given part index (split by "-").
   */
  private int resolveIntParam(String shorthand, Map<String, Object> params, String key, int partIndex, int defaultVal) {
    if (params.containsKey(key)) {
      return ((Number) params.get(key)).intValue();
    }
    if (shorthand != null) {
      String[] parts = shorthand.split("-");
      if (parts.length > partIndex) {
        try {
          return Integer.parseInt(parts[partIndex]);
        } catch (NumberFormatException ignored) {
        }
      }
    }
    return defaultVal;
  }

  /**
   * Resolves a double parameter from the params map first, then falls back to
   * parsing the shorthand string at the given part index (split by "-").
   */
  private double resolveDoubleParam(String shorthand, Map<String, Object> params, String key, int partIndex, double defaultVal) {
    if (params.containsKey(key)) {
      return ((Number) params.get(key)).doubleValue();
    }
    if (shorthand != null) {
      String[] parts = shorthand.split("-");
      if (parts.length > partIndex) {
        try {
          return Double.parseDouble(parts[partIndex]);
        } catch (NumberFormatException ignored) {
        }
      }
    }
    return defaultVal;
  }

  public void primeInstrument(long instrumentId, List<Candle> historicalCandles) {
    if (historicalCandles == null || historicalCandles.isEmpty()) {
      return;
    }

    Deque<Candle> candleHistory = instrumentCandles.computeIfAbsent(instrumentId, k -> new ArrayDeque<>());
    candleHistory.clear();

    for (Candle candle : historicalCandles) {
      // Ghost Candle Fix: Skip 0-volume historical candles for non-SPOT instruments
      if (candle.getVolume() == 0 && instrumentId != constants.getNiftyInstrumentId()) {
        continue;
      }
      if (candleHistory.size() >= constants.getWarmupCandles()) {
        candleHistory.removeFirst();
      }
      candleHistory.addLast(candle);
    }

    List<String> collectedWarnings = new ArrayList<>();
    Map<String, Object> indicatorResults = calculateIndicators(instrumentId, candleHistory, currentConfig, collectedWarnings);

    if (tradeConfig != null && tradeConfig.isVerbose()) {
      StringBuilder logMsg = new StringBuilder();
      logMsg.append(String.format("✅ Warmup complete for instrument %d: %d candles processed.",
        instrumentId, historicalCandles.size()));

      if (!collectedWarnings.isEmpty()) {
        logMsg.append(" | ⚠️ Low history | ");
        logMsg.append(String.join(" | ", collectedWarnings));
      }
      LOG.info(logMsg.toString());
    }

    // Fire initial update so services know indicators are ready (always marked as warmup)
    indicatorsPublisher.fire(new IndicatorsUpdatedEvent(instrumentId, indicatorResults,
      historicalCandles.getLast().getTimestamp(), true));
  }

  public Deque<Candle> getCandleHistory(long instrumentId) {
    return instrumentCandles.getOrDefault(instrumentId, new ArrayDeque<>());
  }
}
