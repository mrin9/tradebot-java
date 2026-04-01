package org.tradebot.api;

import static com.mongodb.client.model.Projections.excludeId;

import io.smallrye.common.annotation.Blocking;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.bson.Document;
import org.tradebot.repository.StrategyConfigRepository;

@Path("/api/strategy-indicators")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
@ApplicationScoped
@Blocking
public class StrategyIndicatorResource {

    @Inject
    StrategyConfigRepository repository;

    @GET
    public List<Document> getStrategies() {
        return repository.findAllDocuments(excludeId());
    }

    @GET
    @Path("/{id}")
    public Document getStrategy(@PathParam("id") String id) {
        Document strategy = repository.findByObjectIdOrStrategyId(id, excludeId());
        if (strategy != null) {
            return strategy;
        }
        throw new NotFoundException("Strategy not found");
    }

    @POST
    public Response createStrategy(Document strategy) {
        repository.insert(strategy);
        return Response.status(Response.Status.CREATED)
                .entity(Map.of("id", strategy.get("_id").toString(), "status", "created"))
                .build();
    }

    @PUT
    @Path("/{id}")
    public Response updateStrategy(@PathParam("id") String id, Document strategy) {
        repository.update(id, strategy);
        return Response.ok(Map.of("status", "updated")).build();
    }

    @POST
    @Path("/reset")
    public Response resetStrategies() {
        repository.deleteAll();
        
        List<Document> indicators = new ArrayList<>();
        
        // Dummy Reference Strategy
        indicators.add(new Document()
                .append("strategyId", "dummy-reference-strategy")
                .append("name", "Reference indicators dictionary")
                .append("enabled", false)
                .append("timeframeSeconds", 300)
                .append("indicators", List.of(
                        new Document("indicator", "ema-5").append("InstrumentType", "SPOT"),
                        new Document("indicator", "sma-50").append("InstrumentType", "SPOT"),
                        new Document("indicator", "rsi-14").append("InstrumentType", "SPOT"),
                        new Document("indicator", "atr-14").append("InstrumentType", "SPOT"),
                        new Document("indicator", "macd-12-26-9").append("InstrumentType", "SPOT"),
                        new Document("indicator", "supertrend-10-3").append("InstrumentType", "SPOT"),
                        new Document("indicator", "bbands-20-2").append("InstrumentType", "SPOT"),
                        new Document("indicator", "vwap").append("InstrumentType", "SPOT"),
                        new Document("indicator", "obv").append("InstrumentType", "SPOT"),
                        new Document("indicator", "price").append("InstrumentType", "SPOT")
                ))
        );

        // Triple Confirmation Strategy
        indicators.add(new Document()
                .append("strategyId", "triple-confirmation")
                .append("name", "Triple Confirmation Momentum Strategy")
                .append("enabled", true)
                .append("timeframeSeconds", 180)
                .append("pythonStrategyPath", "packages/tradeflow/python_strategies.py:TripleLockStrategy")
                .append("indicators", List.of(
                        new Document("indicator", "ema-5").append("InstrumentType", "SPOT"),
                        new Document("indicator", "ema-21").append("InstrumentType", "SPOT"),
                        new Document("indicator", "ema-5").append("InstrumentType", "OPTIONS_BOTH"),
                        new Document("indicator", "ema-21").append("InstrumentType", "OPTIONS_BOTH")
                ))
        );

        repository.insertMany(indicators);
        
        return Response.ok(Map.of("status", "ok", "message", "Strategy indicators reset to factory defaults")).build();
    }
}
