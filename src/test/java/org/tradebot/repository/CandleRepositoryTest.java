package org.tradebot.repository;

import com.mongodb.client.FindIterable;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

@QuarkusTest
public class CandleRepositoryTest {

  @Inject
  CandleRepository candleRepository;

  @InjectMock
  MongoConnectionManager connectionManager;

  @Test
  public void testFindRecentBefore() {
    // Mocking MongoDB structure
    MongoDatabase mockDb = mock(MongoDatabase.class);
    MongoCollection<Document> mockCollection = mock(MongoCollection.class);
    FindIterable<Document> mockIterable = mock(FindIterable.class);

    when(connectionManager.getDatabase()).thenReturn(mockDb);
    when(mockDb.getCollection(anyString())).thenReturn(mockCollection);
    when(mockCollection.find(any(Bson.class))).thenReturn(mockIterable);
    when(mockIterable.sort(any(Bson.class))).thenReturn(mockIterable);
    when(mockIterable.limit(anyInt())).thenReturn(mockIterable);
    when(mockIterable.into(any())).thenReturn(new ArrayList<>());

    Instant before = Instant.parse("2026-03-19T10:00:00Z");

    // Target: Verify the filter uses $lt with the correct timestamp
    candleRepository.findRecentBefore("nifty_candle", 1L, before.getEpochSecond(), 100);

    ArgumentCaptor<Bson> filterCaptor = ArgumentCaptor.forClass(Bson.class);
    verify(mockCollection).find(filterCaptor.capture());

    String filterJson = filterCaptor.getValue().toBsonDocument().toJson();
    assertTrue(filterJson.contains("\"$lt\": " + before.getEpochSecond()),
      "Filter should contain $lt with the epoch second of 'before'. Filter: " + filterJson);
  }
}
