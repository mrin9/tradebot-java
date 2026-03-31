package org.tradebot.utils;
 
import static org.assertj.core.api.Assertions.assertThat;
 
import io.quarkus.test.junit.QuarkusTest;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
 
@QuarkusTest
public class TradeFormatterTest {
 
  @Test
  public void testFormatIndicatorStateGrouping() {
    Map<String, Object> indicators = new LinkedHashMap<>();
    indicators.put("active-ema-5", 100.0);
    indicators.put("active-ema-21", 110.0);
    indicators.put("active-ema-5-prev", 99.0);
    indicators.put("active-ema-21-prev", 109.0);
    indicators.put("nifty-ema-5", 22000.0);
    indicators.put("macd-12-26-9", 1.0);
    indicators.put("macd-12-26-9-signal", 0.5);
    indicators.put("macd-12-26-9-hist", 0.5);
 
    String result = TradeFormatter.formatIndicatorState(indicators);
 
    // Expectations:
    // ACTIVE ema 5 ~ 21: 100.00 ~ 110.00 | NIFTY ema 5: 22000.00 | OTHER macd 12-26-9: 1.00,0.50,0.50 | ACTIVE ema-prev 5 ~ 21: 99.00 ~ 109.00
    // Note: indicator type and params separated by space, params joined by " ~ ", values joined by " ~ ", multi-value by ","
    
    assertThat(result).contains("ACTIVE ema 5 ~ 21: 100.00 ~ 110.00");
    assertThat(result).contains("NIFTY ema 5: 22000.00");
    assertThat(result).contains("OTHER macd 12-26-9: 1.00,0.50,0.50");
    assertThat(result).contains("ACTIVE ema-prev 5 ~ 21: 99.00 ~ 109.00");
  }
 
  @Test
  public void testFormatHeartbeat() {
    Map<String, Object> indicators = Map.of("active-ema-5", 100.0);
    String heartbeat = TradeFormatter.formatHeartbeat("10:00 - 10:05", "SPOT", indicators, "None", "NIFTY26MAR23300CE", "NIFTY26MAR23300PE");
    
    // 💚 HEARTBEAT  [SPOT Candle: 10:00 - 10:05]  |  trade: None , active: NIFTY26MAR23300CE , inverse: NIFTY26MAR23300PE | Indicators: ACTIVE ema 5: 100.00
    assertThat(heartbeat).startsWith("💚 HEARTBEAT  [SPOT Candle: 10:00 - 10:05]");
    assertThat(heartbeat).contains("|  trade: None , active: NIFTY26MAR23300CE , inverse: NIFTY26MAR23300PE |");
    assertThat(heartbeat).contains("Indicators: ACTIVE ema 5: 100.00");
  }

  @Test
  public void testFormatSignal() {
    Map<String, Object> indicators = Map.of("active-ema-5", 100.0);
    String signal = TradeFormatter.formatSignal("BUY", "CROSSOVER", Instant.now(), 60, indicators, false, "NIFTY-CE", "NIFTY-PE");
    
    // 🚩 Signal: BUY (CROSSOVER) | Time: ... | Timeframe: 60s | active:NIFTY-CE, inverse:NIFTY-PE | State: ACTIVE ema 5: 100.00
    assertThat(signal).contains("Signal: BUY (CROSSOVER)");
    assertThat(signal).contains("State: ACTIVE ema 5: 100.00");
  }
}
