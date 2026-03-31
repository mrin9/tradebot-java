package org.tradebot.services;

import com.mongodb.bulk.BulkWriteResult;
import io.vertx.core.json.JsonObject;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.jboss.logging.Logger;
import org.tradebot.core.config.MarketConstants;
import org.tradebot.core.config.TradeConfig;
import org.tradebot.repository.CandleRepository;
import org.tradebot.repository.MasterDataRepository;
import org.tradebot.xts.XtsApi;
import org.tradebot.xts.XtsNormalizer;
import org.tradebot.xts.XtsSessionManager;

@ApplicationScoped
public class DataSyncService {

  private static final Logger LOG = Logger.getLogger(DataSyncService.class);
  private static final DateTimeFormatter OHLC_DATE_FORMAT = DateTimeFormatter.ofPattern("MMM dd yyyy HHmmss");

  @Inject
  XtsSessionManager sessionManager;

  @Inject
  MasterDataRepository masterRepository;

  @Inject
  CandleRepository candleRepository;

  @Inject
  ContractDiscoveryService contractDiscovery;

  @Inject
  MarketConstants constants;

  @Inject
  TradeConfig tradeConfig;

  public void updateMasterData() {
    XtsApi client = sessionManager.getMarketClient();
    String segments = "NSECM,NSEFO";

    LOG.infof("Fetching master data for segments: %s", segments);
    String response = client.getMaster(segments);

    // The getMaster in XtsApi currently treats response as string, but check if
    // it's JSON wrapped
    // In Python it was response["result"]
    // My XtsApi.getMaster returns response.body() which for XTS is usually just the
    // giant CSV/Pipe dump string
    // but let's be careful. If it's a JSON string, we might need to extract
    // 'result'.

    String content = response;
    if (response.startsWith("{")) {
      JsonObject json = new JsonObject(response);
      if (json.containsKey("result")) {
        content = json.getString("result");
      }
    }

    List<Map<String, Object>> rawDocs = XtsNormalizer.parseXtsMasterData(content);
    List<Map<String, Object>> filtered = filterInstruments(rawDocs);

    LOG.infof("Parsed %d instruments. Filtering...", rawDocs.size());

    masterRepository.markAllAsOld();
    masterRepository.bulkUpsert(filtered);

    long cleaned = masterRepository.cleanup(Arrays.asList("INDEX", "FUTIDX", "OPTIDX"),
      constants.getNiftyInstrumentId());
    LOG.infof("Sync Complete. Instruments: %d, Cleaned: %d", filtered.size(), cleaned);
  }

  private List<Map<String, Object>> filterInstruments(List<Map<String, Object>> rawData) {
    List<String> allowedSeries = Arrays.asList("INDEX", "FUTIDX", "OPTIDX");
    Instant now = Instant.now();
    Instant cutoff = now.plus(30, ChronoUnit.DAYS);

    return rawData.stream()
      .filter(d -> {
        String series = (String) d.get("series");
        long instId = ((Number) d.getOrDefault("exchangeInstrumentID", 0L)).longValue();
        if (instId == constants.getNiftyInstrumentId()) {
          return true; // Nifty Index
        }
        return allowedSeries.contains(series);
      })
      .filter(d -> {
        if ("NSEFO".equals(d.get("exchangeSegment"))) {
          String expiry = (String) d.get("contractExpiration");
          if (expiry == null) {
            return true;
          }
          try {
            Instant exp = Instant.parse(expiry);
            return exp.isAfter(now.minus(1, ChronoUnit.DAYS))
              && exp.isBefore(cutoff);
          } catch (Exception e) {
            return true;
          }
        }
        return true;
      })
      .collect(Collectors.toList());
  }

  public void syncHistory(long instrumentId, ZonedDateTime start, ZonedDateTime end, boolean isIndex) {
    XtsApi client = sessionManager.getMarketClient();
    int segment = isIndex ? 1 : 2;
    String collection = candleRepository.getCollection(isIndex).getNamespace().getCollectionName();

    String startStr = start.format(OHLC_DATE_FORMAT);
    String endStr = end.format(OHLC_DATE_FORMAT);

    if (tradeConfig.isVerbose()) {
      LOG.infof("API Sync history: exchangeInstrumentID:%d, startTime:%s, endTime:%s", instrumentId, startStr,
        endStr);
    }

    JsonObject response = client.getOhlc(segment, instrumentId, startStr, endStr, 60);
    if ("success".equals(response.getString("type"))) {
      String dataResponse = response.getJsonObject("result").getString("dataReponse", "");
      List<Map<String, Object>> ticks = XtsNormalizer.parseOhlcString(dataResponse, instrumentId);
      if (!ticks.isEmpty()) {
        BulkWriteResult result = candleRepository.bulkUpsert(collection, ticks);
        if (tradeConfig.isVerbose()) {
          LOG.infof("Synced %d candles for %d (New: %d, Updated: %d)",
            ticks.size(), instrumentId, result.getUpserts().size(), result.getModifiedCount());
        }
      }
    } else {
      LOG.warnf("Failed to fetch OHLC for %d: %s", instrumentId, response.getString("description"));
    }
  }

  public void ageOut(int days) {
    long cutoffTs = Instant.now().minus(days, ChronoUnit.DAYS).getEpochSecond();
    String niftyColl = candleRepository.getNiftyCollection().getNamespace().getCollectionName();
    String optionsColl = candleRepository.getOptionsCollection().getNamespace().getCollectionName();

    long deletedNifty = candleRepository.deleteBefore(niftyColl, cutoffTs);
    long deletedOptions = candleRepository.deleteBefore(optionsColl, cutoffTs);

    LOG.infof("Age-out complete. Deleted Nifty: %d, Options: %d", deletedNifty, deletedOptions);
  }
}
