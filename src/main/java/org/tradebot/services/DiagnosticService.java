package org.tradebot.services;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.jboss.logging.Logger;
import org.tradebot.core.config.MarketConstants;
import org.tradebot.models.Candle;

@ApplicationScoped
public class DiagnosticService {

  private static final Logger LOG = Logger.getLogger(DiagnosticService.class);
  private static final String DIAGNOSTICS_DIR = "logs/diagnostics";

  @Inject
  MarketConstants constants;

  @Inject
  IndicatorService indicatorService;

  public void dumpActiveIndicators(long instrumentId, String displaySymbol, Map<String, Object> latestIndicators) {
    try {
      Path dir = Paths.get(DIAGNOSTICS_DIR);
      if (!Files.exists(dir)) {
        Files.createDirectories(dir);
      }

      ZoneId zone = ZoneId.of(constants.getTimezone());
      ZonedDateTime now = ZonedDateTime.ofInstant(Instant.now(), zone);
      
      // MMM-dd-HH-mm-ss-{displaySymbol}.csv
      String filename = now.format(DateTimeFormatter.ofPattern("MMM-dd-HH-mm-ss")).toUpperCase() 
          + "-" + displaySymbol + ".csv";
      Path filePath = dir.resolve(filename);

      Deque<Candle> history = indicatorService.getCandleHistory(instrumentId);
      if (history.isEmpty()) {
        LOG.warnf("No candle history found for diagnostics: %d (%s)", instrumentId, displaySymbol);
        return;
      }

      List<String> headers = new ArrayList<>(List.of("Timestamp", "Open", "High", "Low", "Close", "Volume"));
      // Add indicator headers from the latestIndicators keys (excluding price and price-prev if redundant)
      List<String> indicatorKeys = latestIndicators.keySet().stream()
          .filter(k -> !k.equals("price") && !k.equals("price-prev") && !k.startsWith("meta-"))
          .sorted()
          .collect(Collectors.toList());
      headers.addAll(indicatorKeys);

      List<String> lines = new ArrayList<>();
      lines.add(String.join(",", headers));

      DateTimeFormatter csvTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

      for (Candle candle : history) {
        ZonedDateTime candleTime = ZonedDateTime.ofInstant(candle.getTimestamp(), zone);
        StringBuilder sb = new StringBuilder();
        sb.append(candleTime.format(csvTimeFormatter)).append(",");
        sb.append(candle.getOpen()).append(",");
        sb.append(candle.getHigh()).append(",");
        sb.append(candle.getLow()).append(",");
        sb.append(candle.getClose()).append(",");
        sb.append(candle.getVolume());

        // Note: Historical indicators are not easily available for past candles in the current architecture
        // unless we re-calculate them or store them.
        // For now, only the LATEST row will have indicators if we want to be accurate, 
        // OR we just fill the indicators for the last row.
        
        if (candle.equals(history.getLast())) {
          for (String key : indicatorKeys) {
            sb.append(",").append(latestIndicators.get(key));
          }
        } else {
          for (int i = 0; i < indicatorKeys.size(); i++) {
            sb.append(",");
          }
        }
        lines.add(sb.toString());
      }

      Files.write(filePath, lines);
      LOG.infof("📂 Diagnostic dump created: %s", filePath.toAbsolutePath());

    } catch (IOException e) {
      LOG.error("Failed to create diagnostic dump", e);
    }
  }
}
