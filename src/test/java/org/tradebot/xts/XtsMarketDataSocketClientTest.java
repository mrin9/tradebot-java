package org.tradebot.xts;

import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.tradebot.models.Candle;
import org.tradebot.services.DataIngestionService;
import org.tradebot.services.XtsMarketDataSocketClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@QuarkusTest
public class XtsMarketDataSocketClientTest {

  @Inject
  XtsMarketDataSocketClient socketClient;

  @InjectMock
  DataIngestionService ingestionService;

  @BeforeEach
  public void setup() {
    Mockito.reset(ingestionService);
  }

  @Test
  public void testProcessTouchlineEvent() {
    // Event 1501: Touchline
    // Raw data from XTS usually looks like a JSON string or object
    String raw1501 = "{\"Touchline\":{\"ExchangeSegment\":1,\"ExchangeInstrumentID\":26000,\"LastTradedPrice\":24050.5,\"LastTradedTime\":1710744000}}";

    socketClient.processEvent("1501", raw1501);

    ArgumentCaptor<Candle> captor = ArgumentCaptor.forClass(Candle.class);
    verify(ingestionService, times(1)).processRawTick(captor.capture(), eq(false), eq(true));

    Candle tick = captor.getValue();
    assertThat(tick.getInstrumentId()).isEqualTo(26000L);
    assertThat(tick.getClose()).isEqualTo(24050.5);
  }

  @Test
  public void testProcessMarketDataEvent() {
    // Event 1505: Market Data (OHLC)
    String raw1505 = "{\"ExchangeSegment\":1,\"ExchangeInstrumentID\":26000,\"Open\":24000.0,\"High\":24100.0,\"Low\":23950.0,\"Close\":24050.0,\"LastTradedTime\":1710744000}";

    socketClient.processEvent("1505", raw1505);

    ArgumentCaptor<Candle> captor = ArgumentCaptor.forClass(Candle.class);
    verify(ingestionService, times(1)).processRawTick(captor.capture(), eq(false), eq(true));

    Candle tick = captor.getValue();
    assertThat(tick.getInstrumentId()).isEqualTo(26000L);
    assertThat(tick.getOpen()).isEqualTo(24000.0);
    assertThat(tick.getHigh()).isEqualTo(24100.0);
    assertThat(tick.getLow()).isEqualTo(23950.0);
    assertThat(tick.getClose()).isEqualTo(24050.0);
  }
}
