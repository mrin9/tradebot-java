package org.tradebot.repository;

import static com.mongodb.client.model.Filters.eq;
import static com.mongodb.client.model.Projections.exclude;
import static com.mongodb.client.model.Projections.excludeId;
import static com.mongodb.client.model.Projections.fields;
import static com.mongodb.client.model.Sorts.descending;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.ReplaceOptions;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.bson.Document;
import org.jboss.logging.Logger;
import org.tradebot.core.config.MarketConstants;
import org.tradebot.dto.BacktestDto;
import org.tradebot.models.Position;
import org.tradebot.models.StrategyConfig;

/**
 * Access to the backtest summaries collection.
 */
@ApplicationScoped
public class BacktestRepository {

  private static final Logger LOG = Logger.getLogger(BacktestRepository.class);

  @Inject
  MongoConnectionManager connectionManager;

  @Inject
  MarketConstants constants;

  private final ObjectMapper mapper = new ObjectMapper()
      .registerModule(new JavaTimeModule())
      .disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

  private MongoCollection<Document> getCollection() {
    return connectionManager.getDatabase().getCollection(constants.getBacktestCollection());
  }

  public void saveSessionSummary(String sessionId, List<Position> trades, double totalPnL, double initialCapital, Document strategyConfigDoc, java.util.Map<String, Double> dailyPnl) {
    // 1. Build the Record-based structure
    List<BacktestDto.InstrumentRef> instrumentsTraded = new ArrayList<>();
    java.util.Set<Long> uniqueIds = new java.util.HashSet<>();
    List<BacktestDto.TradeCycle> tradeCycles = new ArrayList<>();

    for (Position p : trades) {
        if (uniqueIds.add(p.getInstrumentId())) {
            instrumentsTraded.add(new BacktestDto.InstrumentRef(
                String.valueOf(p.getInstrumentId()), 
                p.getDisplaySymbol()
            ));
        }

        BacktestDto.TradeEvent entry = new BacktestDto.TradeEvent(
            p.getEntryTime(),
            p.getEntryPrice(),
            p.getInitialQuantity(),
            p.getIntent() != null ? p.getIntent().toString() : "UNKNOWN",
            p.getEntryNiftyPrice(),
            p.isContinuity(),
            null, null, 0.0
        );

        List<BacktestDto.TargetHit> targets = p.getTargetHits().stream()
            .map(h -> new BacktestDto.TargetHit(
                h.step(), h.time(), h.price(), h.quantity(), h.actionPnl(), h.niftyPrice(), h.msg()
            )).toList();

        BacktestDto.TradeEvent exit = null;
        if (p.getExitInfo() != null) {
            Position.ExitInfo ei = p.getExitInfo();
            exit = new BacktestDto.TradeEvent(
                ei.time(), ei.price(), ei.quantity(), null, ei.niftyPrice(), false,
                ei.reason(), ei.reasonDescription(), ei.actionPnl()
            );
        }

        tradeCycles.add(new BacktestDto.TradeCycle(
            p.getCycleId(),
            String.valueOf(p.getInstrumentId()),
            p.getDisplaySymbol(),
            p.getInitialSlPrice(),
            p.getRealizedPnl(),
            entry,
            targets,
            exit,
            p.getStatus()
        ));
    }

    BacktestDto.Summary summary = new BacktestDto.Summary(
        initialCapital,
        initialCapital + totalPnL,
        totalPnL,
        (totalPnL / initialCapital) * 100,
        trades.size(),
        constants.getNiftyLotSize()
    );

    // 1. Create Session DTO
    // We prioritize the raw strategyConfigDoc as the config to preserve flexible metadata (dates, string budget, etc.)
    BacktestDto.Session session = new BacktestDto.Session(
        sessionId,
        strategyConfigDoc,
        "COMPLETED",
        summary,
        instrumentsTraded,
        tradeCycles,
        dailyPnl,
        Instant.now(),
        Instant.now()
    );

    // 2. Persist using Document
    try {
        @SuppressWarnings("unchecked")
        Map<String, Object> map = mapper.convertValue(session, Map.class);
        
        Document doc = new Document(map);
        getCollection().replaceOne(eq("sessionId", sessionId), doc, new ReplaceOptions().upsert(true));
    } catch (Exception e) {
        LOG.errorf(e, "Error saving session summary for %s", sessionId);
    }
  }

  public List<BacktestDto.Session> findAll(int limit) {
    List<Document> docs = new ArrayList<>();
    getCollection().find()
      .projection(fields(
        excludeId(),
        exclude("tradeCycles", "instrumentsTraded")
      ))
      .sort(descending("createdAt"))
      .limit(limit)
      .forEach(docs::add);
    
    return docs.stream().map(doc -> {
        try {
            return mapper.convertValue(doc, BacktestDto.Session.class);
        } catch (Exception e) {
            LOG.errorf(e, "Error mapping backtest session document: %s", doc.get("sessionId"));
            return null;
        }
    })
    .filter(java.util.Objects::nonNull)
    .toList();
  }

  public BacktestDto.Session findBySessionId(String sessionId) {
    Document doc = getCollection().find(eq("sessionId", sessionId))
      .projection(excludeId())
      .first();
    
    if (doc == null) return null;
    
    try {
        return mapper.convertValue(doc, BacktestDto.Session.class);
    } catch (Exception e) {
        LOG.errorf(e, "Error mapping backtest session %s", sessionId);
        return null;
    }
  }
}
