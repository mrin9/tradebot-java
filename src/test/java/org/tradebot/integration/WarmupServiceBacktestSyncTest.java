package org.tradebot.integration;

import com.mongodb.MongoNamespace;
import com.mongodb.client.MongoCollection;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.tradebot.core.config.TradeConfig;
import org.tradebot.repository.CandleRepository;
import org.tradebot.services.DataSyncService;
import org.tradebot.services.WarmupService;
import org.tradebot.xts.XtsApi;
import org.tradebot.xts.XtsSessionManager;

import java.util.ArrayList;
import java.util.List;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@QuarkusTest
public class WarmupServiceBacktestSyncTest {

  @Inject
  WarmupService warmupService;

  @Inject
  TradeConfig tradeConfig;

  @InjectMock
  CandleRepository candleRepository;

  @InjectMock
  DataSyncService dataSyncService;

  @InjectMock
  XtsSessionManager sessionManager;

  @SuppressWarnings("unchecked")
  @Test
  public void testSyncSuppressedInBacktestWhenNotAuthenticated() {
    // 1. Enable backtest mode
    tradeConfig.setBacktestMode(true);

    // 2. Mock unauthenticated XTS
    XtsApi mockApi = Mockito.mock(XtsApi.class);
    when(mockApi.isAuthenticated()).thenReturn(false);
    when(sessionManager.getMarketClient()).thenReturn(mockApi);

    // 3. Mock insufficient data in DB
    MongoCollection<Document> mockColl = Mockito.mock(MongoCollection.class);
    MongoNamespace mockNamespace = new MongoNamespace("db", "nifty_candle");
    when(mockColl.getNamespace()).thenReturn(mockNamespace);
    when(candleRepository.getCollection(anyBoolean())).thenReturn(mockColl);

    List<Document> initialDocs = new ArrayList<>();
    initialDocs.add(new Document("i", 26000L).append("t", 1000L).append("o", 10.0).append("h", 11.0).append("l", 9.0).append("c", 10.5).append("v", 100L));
    when(candleRepository.findRecent(anyString(), anyLong(), anyInt())).thenReturn(initialDocs);

    // 4. Run warmup
    warmupService.runWarmup(26000L, true, null, 100);

    // 5. Verify syncHistory was NOT called
    verify(dataSyncService, Mockito.times(0)).syncHistory(anyLong(), any(), any(), anyBoolean());
  }

  @SuppressWarnings("unchecked")
  @Test
  public void testSyncAllowedInLiveEvenIfInitiallyNotAuthenticated() {
    // 1. Disable backtest mode (Live mode)
    tradeConfig.setBacktestMode(false);

    // 2. Mock initial state: not authenticated, but ensureAuthenticated will be called
    XtsApi mockApi = Mockito.mock(XtsApi.class);
    when(mockApi.isAuthenticated()).thenReturn(false);
    when(sessionManager.getMarketClient()).thenReturn(mockApi);

    // 3. Mock insufficient data in DB
    MongoCollection<Document> mockColl = Mockito.mock(MongoCollection.class);
    MongoNamespace mockNamespace = new MongoNamespace("db", "nifty_candle");
    when(mockColl.getNamespace()).thenReturn(mockNamespace);
    when(candleRepository.getCollection(anyBoolean())).thenReturn(mockColl);

    List<Document> initialDocs = new ArrayList<>();
    initialDocs.add(new Document("i", 26000L).append("t", 1000L).append("o", 10.0).append("h", 11.0).append("l", 9.0).append("c", 10.5).append("v", 100L));
    when(candleRepository.findRecent(anyString(), anyLong(), anyInt())).thenReturn(initialDocs);

    // 4. Run warmup
    warmupService.runWarmup(26000L, true, null, 100);

    // 5. Verify syncHistory WAS called (because it's live mode)
    verify(dataSyncService, Mockito.atLeastOnce()).syncHistory(anyLong(), any(), any(), anyBoolean());
  }
}
