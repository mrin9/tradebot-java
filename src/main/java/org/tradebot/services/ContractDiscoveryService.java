package org.tradebot.services;

import io.quarkus.cache.CacheResult;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import org.tradebot.core.config.MarketConstants;
import org.tradebot.core.logging.StructuredLogger;
import org.tradebot.models.Instrument;
import org.tradebot.models.enums.InstrumentCategoryType;
import org.tradebot.repository.MasterDataRepository;

@ApplicationScoped
public class ContractDiscoveryService {

  @Inject
  MasterDataRepository masterDataRepository;

  @Inject
  StructuredLogger logger;

  @Inject
  MarketConstants constants;

  // On startup, we can pre-warm the cache for today
  public void onStart(@Observes StartupEvent event) {
    logger.info("Initializing ContractDiscoveryService cache", "symbol", "NIFTY", "series", "OPTIDX");
    loadCache("NIFTY", "OPTIDX", LocalDate.now());
  }

  @CacheResult(cacheName = "contracts-cache")
  public List<Instrument> loadContractsList(String symbol, String series, LocalDate effectiveDate) {
    List<Instrument> instruments = masterDataRepository.findContractsBySymbolAndSeries(symbol, series, effectiveDate);
    logger.info("Loaded contracts into cache", "symbol", symbol, "series", series, "count", instruments.size());
    return instruments;
  }

  public void loadCache(String symbol, String series, LocalDate effectiveDate) {
    loadContractsList(symbol, series, effectiveDate);
  }

  public Instrument resolveOptionContract(double strike, boolean isCe, String symbol, String series, LocalDate currentDate) {
    return resolveOptionContractWithFallback(strike, isCe, symbol, series, currentDate, strike); // Default to no fallback logic if ATM not provided
  }

  public Instrument resolveOptionContractWithFallback(double targetStrike, boolean isCe, String symbol, String series, LocalDate currentDate, double atmStrike) {
    InstrumentCategoryType targetCategory = isCe ? InstrumentCategoryType.CE : InstrumentCategoryType.PE;

    List<Instrument> cached = loadContractsList(symbol, series, currentDate);

    if (cached != null && !cached.isEmpty()) {
      // 1. Try exact match
      Instrument exact = cached.stream()
        .filter(i -> i.getStrikePrice() != null && Math.abs(i.getStrikePrice() - targetStrike) < 0.1)
        .filter(i -> i.getCategoryType() == targetCategory)
        .filter(i -> i.getExpiryDate() != null && !i.getExpiryDate().isBefore(currentDate))
        .min(Comparator.comparing(Instrument::getExpiryDate))
        .orElse(null);

      if (exact != null) {
        return exact;
      }

      // 2. Fallback: Find nearest in the same direction
      // Direction is determined by targetStrike vs atmStrike
      List<Instrument> candidates = cached.stream()
        .filter(i -> i.getCategoryType() == targetCategory)
        .filter(i -> i.getExpiryDate() != null && !i.getExpiryDate().isBefore(currentDate))
        .sorted(Comparator.comparing(Instrument::getExpiryDate).thenComparing(Instrument::getStrikePrice))
        .collect(Collectors.toList());

      if (candidates.isEmpty()) {
        return fallbackToDb(targetStrike, isCe, symbol, series, currentDate);
      }

      // Filter by the earliest expiry date among candidates
      LocalDate earliestExpiry = candidates.get(0).getExpiryDate();
      List<Instrument> currentExpiryCandidates = candidates.stream()
        .filter(i -> i.getExpiryDate().equals(earliestExpiry))
        .collect(Collectors.toList());

      if (targetStrike > atmStrike) {
        // Looking for higher strike (Furthest OTM for CE, Furthest ITM for PE)
        return currentExpiryCandidates.stream()
          .max(Comparator.comparing(Instrument::getStrikePrice))
          .orElse(null);
      } else if (targetStrike < atmStrike) {
        // Looking for lower strike (Furthest ITM for CE, Furthest OTM for PE)
        return currentExpiryCandidates.stream()
          .min(Comparator.comparing(Instrument::getStrikePrice))
          .orElse(null);
      } else {
        // ATM not found, find closest
        return currentExpiryCandidates.stream()
          .min(Comparator.comparing(i -> Math.abs(i.getStrikePrice() - targetStrike)))
          .orElse(null);
      }
    }

    return fallbackToDb(targetStrike, isCe, symbol, series, currentDate);
  }

  private Instrument fallbackToDb(double strike, boolean isCe, String symbol, String series, LocalDate currentDate) {
    int optionType = isCe ? 3 : 4;

    // Delegate to repository for specific contract lookup
    Instrument instrument = masterDataRepository.findContractByStrikeAndType(symbol, series, strike, optionType, currentDate);

    if (instrument != null) {
      logger.info("Found contract from DB", "symbol", symbol, "type", isCe ? "CE" : "PE", "strike", strike);
      return instrument;
    }

    logger.warn("No contract found", "symbol", symbol, "type", isCe ? "CE" : "PE", "strike", strike, "date", currentDate.toString());
    return null;
  }

  public double getAtmStrike(double spotPrice, int step) {
    return Math.round(spotPrice / step) * step;
  }

  public List<Long> getDailyGridIds(double spotPrice, String symbol, String series, LocalDate currentDate) {
    int strikeCount = constants.getStrikeCount();
    int step = constants.getNiftyStrikeStep();
    double atmStrike = getAtmStrike(spotPrice, step);

    List<Long> gridIds = new ArrayList<>();

    // Always include Nifty Spot
    gridIds.add(constants.getNiftyInstrumentId());

    for (int strikeOffset = -strikeCount; strikeOffset <= strikeCount; strikeOffset++) {
      double targetStrike = atmStrike + (strikeOffset * step);
      Instrument ce = resolveOptionContract(targetStrike, true, symbol, series, currentDate);
      Instrument pe = resolveOptionContract(targetStrike, false, symbol, series, currentDate);
      if (ce != null) {
        gridIds.add(ce.getId());
      }
      if (pe != null) {
        gridIds.add(pe.getId());
      }
    }

    return gridIds.stream().distinct().collect(Collectors.toList());
  }
}
