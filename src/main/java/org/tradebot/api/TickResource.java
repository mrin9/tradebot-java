package org.tradebot.api;

import io.smallrye.common.annotation.Blocking;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import org.bson.Document;
import org.tradebot.core.config.MarketConstants;
import org.tradebot.repository.CandleRepository;
import org.tradebot.repository.MasterDataRepository;
import org.tradebot.utils.CandleUtils;
import org.tradebot.models.Instrument;
import org.tradebot.xts.XtsNormalizer;

@Path("/api/ticks")
@Produces(MediaType.APPLICATION_JSON)
@ApplicationScoped
@Blocking
public class TickResource {

    @Inject
    CandleRepository candleRepository;

    @Inject
    MasterDataRepository masterDataRepository;

    @Inject
    MarketConstants constants;

    @GET
    public Object getTicks(
            @QueryParam("id") String id,
            @QueryParam("candle-interval") @jakarta.ws.rs.DefaultValue("1m") String intervalStr,
            @QueryParam("limit") @jakarta.ws.rs.DefaultValue("1200") int limit,
            @QueryParam("start-dt") String startDt,
            @QueryParam("end-dt") String endDt,
            @QueryParam("skip-metadata") @jakarta.ws.rs.DefaultValue("false") boolean skipMetadata
    ) {
        // 1. Resolve Instrument ID
        long resolvedId;
        try {
            resolvedId = XtsNormalizer.getInstrumentId(masterDataRepository, constants, id);
        } catch (Exception e) {
            throw new jakarta.ws.rs.NotFoundException("Instrument not found: " + id);
        }

        // 2. Choose collection
        String collectionName = (resolvedId == constants.getNiftyInstrumentId()) 
                ? constants.getNiftyCandleCollection() 
                : constants.getOptionsCandleCollection();

        // 3. Time range and Shifting
        long latestT = 0;
        Document latestRecord = candleRepository.findLatest(collectionName, resolvedId);
        if (latestRecord != null) {
            Number n = (Number) latestRecord.get("t");
            latestT = n != null ? n.longValue() : 0L;
        }

        long startT = 0;
        long endT = (latestT > 0) ? latestT : Instant.now().getEpochSecond();

        Long requestedStartT = (startDt != null) ? Instant.parse(startDt).getEpochSecond() : null;
        Long requestedEndT = (endDt != null) ? Instant.parse(endDt).getEpochSecond() : null;

        // Python shifting logic
        if (latestT > 0 && requestedEndT != null && requestedEndT > latestT) {
            long offset = requestedEndT - latestT;
            requestedEndT = latestT;
            if (requestedStartT != null) {
                requestedStartT -= offset;
            }
        }

        if (requestedStartT != null) {
            startT = requestedStartT;
        } else if (requestedEndT == null) {
            startT = Instant.now().minus(5, ChronoUnit.DAYS).getEpochSecond();
        }

        if (requestedEndT != null) {
            endT = requestedEndT;
        }

        // 4. Fetch Data
        int intervalSeconds = parseInterval(intervalStr);
        int fetchLimit = (limit + 1) * (intervalSeconds / 60);
        if (fetchLimit < limit) fetchLimit = limit * 2;
        // Safety cap for fetch
        if (fetchLimit > 5000) fetchLimit = 5000;

        List<Document> data;
        if (requestedStartT != null || requestedEndT != null) {
            data = candleRepository.findByTimeRange(collectionName, resolvedId, startT, endT);
        } else {
            data = candleRepository.findRecentBefore(collectionName, resolvedId, endT, fetchLimit);
        }

        // 5. Aggregate
        List<Document> resultTicks = CandleUtils.aggregate(data, intervalSeconds);
        
        // Remove 'i' from result ticks to match Python
        for (Document doc : resultTicks) {
            doc.remove("i");
            doc.remove("_id");
        }

        // 6. Limit and Metadata
        if (resultTicks.size() > limit) {
            resultTicks = resultTicks.subList(resultTicks.size() - limit, resultTicks.size());
        }

        if (skipMetadata) {
            return resultTicks;
        }

        boolean hasMoreOld = false;
        if (!resultTicks.isEmpty()) {
            Number n = (Number) resultTicks.get(0).get("t");
            long earliestReturnedT = n != null ? n.longValue() : 0L;
            hasMoreOld = candleRepository.hasDataBefore(collectionName, resolvedId, earliestReturnedT);
        }

        boolean hasMoreNew = false;
        if (!resultTicks.isEmpty() && latestT > 0) {
            Number n = (Number) resultTicks.get(resultTicks.size() - 1).get("t");
            long newestReturnedT = n != null ? n.longValue() : 0L;
            hasMoreNew = (newestReturnedT + intervalSeconds) <= latestT;
        }

        return Map.of(
                "ticks", resultTicks,
                "hasMoreOld", hasMoreOld,
                "hasMoreNew", hasMoreNew
        );
    }

    private int parseInterval(String intervalStr) {
        String unit = intervalStr.substring(intervalStr.length() - 1);
        int value = Integer.parseInt(intervalStr.substring(0, intervalStr.length() - 1));
        return switch (unit) {
            case "s" -> value;
            case "m" -> value * 60;
            case "h" -> value * 3600;
            case "d" -> value * 86400;
            default -> 60;
        };
    }
}
