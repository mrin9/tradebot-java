package org.tradebot.logic;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.tradebot.models.Candle;
import org.tradebot.services.DiagnosticService;
import org.tradebot.services.IndicatorService;

@QuarkusTest
public class DiagnosticServiceTest {

  @Inject
  DiagnosticService diagnosticService;

  @Inject
  IndicatorService indicatorService;

  @Test
  public void testDumpActiveIndicators() throws IOException {
    long instId = 99999L;
    String symbol = "TEST_INST";
    
    // Prepare fake history
    Deque<Candle> history = new ArrayDeque<>();
    for (int i = 0; i < 5; i++) {
        Candle c = new Candle();
        c.setInstrumentId(instId);
        c.setTimestamp(Instant.now().minusSeconds((5 - i) * 180));
        c.setOpen(100 + i);
        c.setHigh(105 + i);
        c.setLow(95 + i);
        c.setClose(102 + i);
        c.setVolume(1000 + i);
        history.add(c);
    }
    
    // Prime IndicatorService (or mock it, but we can just use the real one if it's easy)
    indicatorService.primeInstrument(instId, new java.util.ArrayList<>(history));

    Map<String, Object> indicators = new HashMap<>();
    indicators.put("ema-5", 102.5);
    indicators.put("ema-21", 101.0);
    indicators.put("price", 103.0);

    diagnosticService.dumpActiveIndicators(instId, symbol, indicators);

    // Verify file exists
    Path diagDir = Paths.get("logs/diagnostics");
    Assertions.assertTrue(Files.exists(diagDir), "Diagnostics directory should exist");
    
    Path lastFile = Files.list(diagDir)
        .filter(p -> p.toString().endsWith(symbol + ".csv"))
        .findFirst()
        .orElse(null);
    
    Assertions.assertNotNull(lastFile, "Diagnostic CSV file should be created");
    
    String content = Files.readString(lastFile);
    Assertions.assertTrue(content.contains("Timestamp,Open,High,Low,Close,Volume"), "CSV should have headers");
    Assertions.assertTrue(content.contains("ema-21,ema-5"), "CSV should have indicator headers");
    Assertions.assertTrue(content.contains("102.5"), "CSV should contain indicator values");
    
    // Clean up
    Files.deleteIfExists(lastFile);
  }
}
