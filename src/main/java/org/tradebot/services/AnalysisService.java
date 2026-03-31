package org.tradebot.services;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.bson.Document;
import org.jboss.logging.Logger;
import org.ta4j.core.BarSeries;
import org.ta4j.core.BaseBarSeriesBuilder;
import org.tradebot.core.config.MarketConstants;
import org.tradebot.models.Candle;
import org.tradebot.models.Instrument;
import org.tradebot.models.StrategyConfig;
import org.tradebot.repository.CandleRepository;
import org.tradebot.repository.MasterDataRepository;

@ApplicationScoped
public class AnalysisService {

  private static final Logger LOG = Logger.getLogger(AnalysisService.class);

  @Inject
  CandleRepository candleRepository;

  @Inject
  MasterDataRepository masterRepository;

  @Inject
  IndicatorService indicatorService;

  @Inject
  MarketConstants constants;

  public void analyzeCrossovers(String description, String dateStr, String crossover, int timeframeSec, int warmup) {
    LOG.infof("Starting Analysis for %s on %s | Crossover: %s | Timeframe: %ds", description, dateStr, crossover, timeframeSec);

    LocalDate date = LocalDate.parse(dateStr);
    ZoneId zone = ZoneId.of(constants.getTimezone());
    long startTimeSeconds = date.atStartOfDay(zone).toInstant().getEpochSecond();
    long endTimeSeconds = date.plusDays(1).atStartOfDay(zone).toInstant().getEpochSecond();

    // 1. Resolve Instruments
    Instrument activeInstrument = masterRepository.findByDescription(description);
    if (activeInstrument == null) {
      LOG.errorf("Instrument %s not found.", description);
      return;
    }

    // Resolve twin
    String inverseDesc = null;
    if (description.endsWith("CE")) {
      inverseDesc = description.substring(0, description.length() - 2) + "PE";
    } else if (description.endsWith("PE")) {
      inverseDesc = description.substring(0, description.length() - 2) + "CE";
    }
    Instrument inverseInstrument = inverseDesc != null ? masterRepository.findByDescription(inverseDesc) : null;

    // 2. Fetch Data
    List<Candle> activeHistory = fetchWithWarmup(activeInstrument.getId(), startTimeSeconds, endTimeSeconds, warmup, false);
    List<Candle> niftyHistory = fetchWithWarmup(constants.getNiftyInstrumentId(), startTimeSeconds, endTimeSeconds, warmup, true);
    List<Candle> inverseHistory = inverseInstrument != null ? fetchWithWarmup(inverseInstrument.getId(), startTimeSeconds, endTimeSeconds, warmup, false) : new ArrayList<>();

    if (activeHistory.isEmpty()) {
      LOG.warnf("No data found for %s", description);
      return;
    }

    // 3. Resample
    List<Candle> activeResampled = resample(activeHistory, timeframeSec);
    List<Candle> niftyResampled = resample(niftyHistory, timeframeSec);
    List<Candle> inverseResampled = resample(inverseHistory, timeframeSec);

    // 4. Calculate Indicators for crossover detection
    String[] parts = crossover.split("-");
    int fast = Integer.parseInt(parts[1]);
    int slow = Integer.parseInt(parts[2]);

    StrategyConfig config = createConfig(timeframeSec, fast, slow);

    BarSeries activeBarSeries = createSeries(activeResampled, timeframeSec);
    BarSeries niftyBarSeries = createSeries(niftyResampled, timeframeSec);
    BarSeries inverseBarSeries = createSeries(inverseResampled, timeframeSec);

    // Find trigger indices
    List<Integer> triggerIndices = new ArrayList<>();
    for (int i = 1; i < activeBarSeries.getBarCount(); i++) {
      if (activeBarSeries.getBar(i).getBeginTime().toInstant().getEpochSecond() < startTimeSeconds) {
        continue;
      }

      Map<String, Object> currentIndicatorResults = indicatorService.calculateIndicators(activeBarSeries.getSubSeries(0, i + 1), config);
      if (!currentIndicatorResults.containsKey("ema-fast") || !currentIndicatorResults.containsKey("ema-slow")
        || !currentIndicatorResults.containsKey("ema-fast-prev") || !currentIndicatorResults.containsKey("ema-slow-prev")) {
        continue;
      }

      double fastEmaCurrent = (double) currentIndicatorResults.get("ema-fast");
      double slowEmaCurrent = (double) currentIndicatorResults.get("ema-slow");
      double fastEmaPrevious = (double) currentIndicatorResults.get("ema-fast-prev");
      double slowEmaPrevious = (double) currentIndicatorResults.get("ema-slow-prev");

      boolean bullish = fastEmaPrevious <= slowEmaPrevious && fastEmaCurrent > slowEmaCurrent;
      boolean bearish = fastEmaPrevious >= slowEmaPrevious && fastEmaCurrent < slowEmaCurrent;

      if (bullish || bearish) {
        triggerIndices.add(i);
      }
    }

    if (triggerIndices.isEmpty()) {
      LOG.infof("No %s crossovers found for %s on %s", crossover, description, dateStr);
      return;
    }

    // 5. Print Table
    printReport(description, inverseDesc, dateStr, crossover, timeframeSec, triggerIndices, activeBarSeries, niftyBarSeries, inverseBarSeries, config);
  }

  private List<Candle> fetchWithWarmup(long instrumentId, long startTimeSeconds, long endTimeSeconds, int warmup, boolean isIndex) {
    String collection = candleRepository.getCollection(isIndex).getNamespace().getCollectionName();

    // Fetch day data
    List<Document> dayDocs = candleRepository.findRecent(collection, instrumentId, (int) (endTimeSeconds - startTimeSeconds) / 60 + 200);
    List<Candle> dayData = dayDocs.stream()
      .map(this::toCandle)
      .filter(c -> c.getTimestamp().getEpochSecond() >= startTimeSeconds && c.getTimestamp().getEpochSecond() < endTimeSeconds)
      .toList();

    // Fetch warmup
    List<Document> warmupDocs = candleRepository.findRecent(collection, instrumentId, warmup + 100);
    List<Candle> warmupData = warmupDocs.stream()
      .map(this::toCandle)
      .filter(c -> c.getTimestamp().getEpochSecond() < startTimeSeconds)
      .sorted(Comparator.comparing(Candle::getTimestamp).reversed())
      .limit(warmup)
      .sorted(Comparator.comparing(Candle::getTimestamp))
      .toList();

    List<Candle> all = new ArrayList<>(warmupData);
    all.addAll(dayData);
    return all.stream().sorted(Comparator.comparing(Candle::getTimestamp)).collect(Collectors.toList());
  }

  private Candle toCandle(Document doc) {
    Candle candle = new Candle();
    if (doc == null) {
      return candle;
    }

    Object instrumentId = doc.get("i");
    candle.setInstrumentId(instrumentId instanceof Number ? ((Number) instrumentId).longValue() : 0L);

    Object timestamp = doc.get("t");
    candle.setTimestamp(Instant.ofEpochSecond(timestamp instanceof Number ? ((Number) timestamp).longValue() : 0L));

    Object open = doc.get("o");
    candle.setOpen(open instanceof Number ? ((Number) open).doubleValue() : 0.0);

    Object high = doc.get("h");
    candle.setHigh(high instanceof Number ? ((Number) high).doubleValue() : 0.0);

    Object low = doc.get("l");
    candle.setLow(low instanceof Number ? ((Number) low).doubleValue() : 0.0);

    Object close = doc.get("c");
    candle.setClose(close instanceof Number ? ((Number) close).doubleValue() : 0.0);

    Object volume = doc.get("v");
    candle.setVolume(volume instanceof Number ? ((Number) volume).longValue() : 0L);

    return candle;
  }

  private List<Candle> resample(List<Candle> candles, int interval) {
    if (candles.isEmpty()) {
      return new ArrayList<>();
    }

    List<Candle> resampled = new ArrayList<>();
    Candle current = null;
    long currentPeriodStart = -1;

    for (Candle tick : candles) {
      long ts = tick.getTimestamp().getEpochSecond();
      long periodStart = (ts / interval) * interval;

      if (current == null || periodStart != currentPeriodStart) {
        if (current != null) {
          resampled.add(current);
        }
        current = new Candle();
        current.setInstrumentId(tick.getInstrumentId());
        current.setTimestamp(Instant.ofEpochSecond(periodStart));
        current.setOpen(tick.getOpen());
        current.setHigh(tick.getHigh());
        current.setLow(tick.getLow());
        current.setClose(tick.getClose());
        currentPeriodStart = periodStart;
      } else {
        current.setHigh(Math.max(current.getHigh(), tick.getHigh()));
        current.setLow(Math.min(current.getLow(), tick.getLow()));
        current.setClose(tick.getClose());
      }
    }
    if (current != null) {
      resampled.add(current);
    }
    return resampled;
  }

  private BarSeries createSeries(List<Candle> candles, int timeframe) {
    BarSeries series = new BaseBarSeriesBuilder().build();
    ZoneId zone = ZoneId.of(constants.getTimezone());
    for (Candle c : candles) {
      series.addBar(Duration.ofSeconds(timeframe), ZonedDateTime.ofInstant(c.getTimestamp(), zone),
        c.getOpen(), c.getHigh(), c.getLow(), c.getClose(), c.getVolume());
    }
    return series;
  }

  private StrategyConfig createConfig(int timeframe, int fast, int slow) {
    StrategyConfig.IndicatorDef fastIndicatorDef = new StrategyConfig.IndicatorDef("ema", "ema-fast", "SPOT", Map.of("period", fast));
    StrategyConfig.IndicatorDef slowIndicatorDef = new StrategyConfig.IndicatorDef("ema", "ema-slow", "SPOT", Map.of("period", slow));

    return new StrategyConfig(null, null, timeframe, Arrays.asList(fastIndicatorDef, slowIndicatorDef));
  }

  private void printReport(String activeName, String inverseName, String dateStr, String crossover, int timeframeSeconds,
                           List<Integer> triggerIndices, BarSeries activeBarSeries, BarSeries niftyBarSeries, BarSeries inverseBarSeries, StrategyConfig config) {

    System.out.println("\n" + "=".repeat(120));
    System.out.printf("CROSSOVER ANALYSIS: %s | %s | %s | %ds%n", activeName, dateStr, crossover, timeframeSeconds);
    System.out.println("-".repeat(120));
    System.out.printf("%-15s | %-10s | %-10s | %-25s | %-25s", "Time (IST)", "Type", "Price", activeName + " EMA", "NIFTY EMA");
    if (inverseName != null) {
      System.out.printf(" | %-25s", inverseName + " EMA");
    }
    System.out.println("\n" + "-".repeat(120));

    for (int idx : triggerIndices) {
      ZonedDateTime time = activeBarSeries.getBar(idx).getEndTime();
      String timeStr = time.format(DateTimeFormatter.ofPattern("HH:mm:ss"));

      Map<String, Object> activeIndicatorResults = indicatorService.calculateIndicators(activeBarSeries.getSubSeries(0, idx + 1), config);
      Map<String, Object> niftyIndicatorResults = niftyBarSeries.getBarCount() > idx ? indicatorService.calculateIndicators(niftyBarSeries.getSubSeries(0, idx + 1), config) : null;
      Map<String, Object> inverseIndicatorResults = inverseBarSeries.getBarCount() > idx ? indicatorService.calculateIndicators(inverseBarSeries.getSubSeries(0, idx + 1), config) : null;

      boolean bullish = (double) activeIndicatorResults.get("ema-fast") > (double) activeIndicatorResults.get("ema-slow");
      String type = bullish ? "\u001B[32mBULLISH\u001B[0m" : "\u001B[31mBEARISH\u001B[0m";

      double price = activeBarSeries.getBar(idx).getClosePrice().doubleValue();
      String emaActive = formatEma(activeIndicatorResults);
      String emaNifty = niftyIndicatorResults != null ? formatEma(niftyIndicatorResults) : "N/A";
      String emaInverse = inverseIndicatorResults != null ? formatEma(inverseIndicatorResults) : "N/A";

      System.out.printf("%-15s | %-19s | %-10.2f | %-25s | %-25s", timeStr, type, price, emaActive, emaNifty);
      if (inverseName != null) {
        System.out.printf(" | %-25s", emaInverse);
      }
      System.out.println();
    }
    System.out.println("=".repeat(120) + "\n");
  }

  private String formatEma(Map<String, Object> indicatorResults) {
    if (indicatorResults == null || !indicatorResults.containsKey("ema-fast") || !indicatorResults.containsKey("ema-slow")) {
      return "N/A";
    }
    double fastEma = (double) indicatorResults.get("ema-fast");
    double slowEma = (double) indicatorResults.get("ema-slow");
    String icon = fastEma > slowEma ? "🟢" : "🔴";
    return String.format("%s %.1f - %.1f", icon, fastEma, slowEma);
  }
}
