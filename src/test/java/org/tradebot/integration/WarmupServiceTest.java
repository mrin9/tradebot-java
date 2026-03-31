package org.tradebot.integration;

import com.mongodb.MongoNamespace;
import com.mongodb.client.MongoCollection;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.tradebot.models.Candle;
import org.tradebot.repository.CandleRepository;
import org.tradebot.services.DataSyncService;
import org.tradebot.services.WarmupService;

import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@QuarkusTest
public class WarmupServiceTest {

  @Inject
  WarmupService warmupService;

  @InjectMock
  CandleRepository candleRepository;

  @InjectMock
  DataSyncService dataSyncService;

  @SuppressWarnings("unchecked")
  @Test
  public void testWarmupWithExistingData() {
    // Mocking MongoCollection to avoid NPE in runWarmup
    MongoCollection<Document> mockColl = Mockito.mock(MongoCollection.class);
    MongoNamespace mockNamespace = new MongoNamespace("db", "nifty_candle");
    when(mockColl.getNamespace()).thenReturn(mockNamespace);
    when(candleRepository.getNiftyCollection()).thenReturn(mockColl);
    when(candleRepository.getCollection(true)).thenReturn(mockColl);

    List<Document> mockDocs = new ArrayList<>();
    for (int i = 0; i < 100; i++) {
      mockDocs.add(new Document("i", 26000L).append("t", (long) i).append("o", 10.0).append("h", 11.0).append("l", 9.0).append("c", 10.5).append("v", 100L));
    }

    when(candleRepository.findRecent(anyString(), eq(26000L), eq(100))).thenReturn(mockDocs);

    List<Candle> result = warmupService.runWarmup(26000L, true, null, 100);

    assertThat(result).hasSize(100);
    assertThat(result.getFirst().getInstrumentId()).isEqualTo(26000L);
    // Should NOT trigger sync if data is sufficient (100 >= 100*0.8)
    verify(dataSyncService, Mockito.times(0)).syncHistory(anyLong(), any(), any(), anyBoolean());
  }

  @SuppressWarnings("unchecked")
  @Test
  public void testWarmupWithInsufficientDataTriggersSync() {
    // Mocking MongoCollection to avoid NPE in runWarmup
    MongoCollection<Document> mockColl = Mockito.mock(MongoCollection.class);
    MongoNamespace mockNamespace = new MongoNamespace("db", "options_candle");
    when(mockColl.getNamespace()).thenReturn(mockNamespace);
    when(candleRepository.getOptionsCollection()).thenReturn(mockColl);
    when(candleRepository.getCollection(false)).thenReturn(mockColl);

    List<Document> initialDocs = new ArrayList<>();
    initialDocs.add(new Document("i", 12345L).append("t", 1000L).append("o", 10.0).append("h", 11.0).append("l", 9.0).append("c", 10.5).append("v", 100L));

    when(candleRepository.findRecent(anyString(), eq(12345L), eq(100))).thenReturn(initialDocs);

    warmupService.runWarmup(12345L, false, null, 100);

    // Should trigger sync because 1 doc < 80 threshold
    verify(dataSyncService).syncHistory(eq(12345L), any(ZonedDateTime.class), any(ZonedDateTime.class), eq(false));
  }
}
