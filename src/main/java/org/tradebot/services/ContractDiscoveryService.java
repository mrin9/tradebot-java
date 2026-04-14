package org.tradebot.services;

import io.quarkus.cache.CacheResult;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import org.jboss.logging.Logger;
import org.tradebot.core.config.MarketConstants;
import org.tradebot.core.config.TradeConfig;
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

  @Inject
  TradeConfig tradeConfig;

  private static final Logger LOG = Logger.getLogger(ContractDiscoveryService.class);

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
    return resolveOptionContractWithFallback(strike, isCe, symbol, series, currentDate, strike, null);
  }

  /**
   * Overload with time awareness for expiry jump.
   */
  public Instrument resolveOptionContract(double strike, boolean isCe, String symbol, String series, LocalDate currentDate, LocalTime currentTime) {
    return resolveOptionContractWithFallback(strike, isCe, symbol, series, currentDate, strike, currentTime);
  }

  public Instrument resolveOptionContractWithFallback(double targetStrike, boolean isCe, String symbol, String series, LocalDate currentDate, double atmStrike) {
    return resolveOptionContractWithFallback(targetStrike, isCe, symbol, series, currentDate, atmStrike, null);
  }

  public Instrument resolveOptionContractWithFallback(double targetStrike, boolean isCe, String symbol, String series, LocalDate currentDate, double atmStrike, LocalTime currentTime) {
    InstrumentCategoryType targetCategory = isCe ? InstrumentCategoryType.CE : InstrumentCategoryType.PE;

    List<Instrument> cached = loadContractsList(symbol, series, currentDate);

    if (cached != null && !cached.isEmpty()) {
      // 1. Gather all active expiries on or after today
      List<LocalDate> expiries = cached.stream()
        .filter(i -> i.getExpiryDate() != null && !i.getExpiryDate().isBefore(currentDate))
        .map(Instrument::getExpiryDate)
        .distinct()
        .sorted()
        .collect(Collectors.toList());

      if (expiries.isEmpty()) {
        return fallbackToDb(targetStrike, isCe, symbol, series, currentDate);
      }

      LocalDate targetExpiry = expiries.getFirst();

      // 2. Expiry Jump Logic: If nearest expiry is TODAY and time >= cutoff, jump to next week
      if (currentTime != null && targetExpiry.equals(currentDate)) {
        LocalTime cutoff = LocalTime.parse(tradeConfig.getTradeExpiryJumpCutoff());
        if (!currentTime.isBefore(cutoff)) {
          if (expiries.size() > 1) {
            LocalDate nextExpiry = expiries.get(1);
            LOG.infof("⏭️ Expiry Jump Triggered! Time %s >= %s on expiry day. Switching from %s to %s",
              currentTime, cutoff, targetExpiry, nextExpiry);
            targetExpiry = nextExpiry;
          } else {
            LOG.warnf("⚠️ Expiry Jump Triggered but no next week contract found. Sticking with %s", targetExpiry);
          }
        }
      }

      // 3. Try exact match at targetExpiry
      final LocalDate finalTargetExpiry = targetExpiry;
      Instrument exact = cached.stream()
        .filter(i -> i.getStrikePrice() != null && Math.abs(i.getStrikePrice() - targetStrike) < 0.1)
        .filter(i -> i.getCategoryType() == targetCategory)
        .filter(i -> i.getExpiryDate() != null && i.getExpiryDate().equals(finalTargetExpiry))
        .findFirst()
        .orElse(null);

      if (exact != null) {
        return exact;
      }

      // 4. Fallback: Find nearest strike in the same expiry and direction
      List<Instrument> candidates = cached.stream()
        .filter(i -> i.getCategoryType() == targetCategory)
        .filter(i -> i.getExpiryDate() != null && i.getExpiryDate().equals(finalTargetExpiry))
        .sorted(Comparator.comparing(Instrument::getStrikePrice))
        .collect(Collectors.toList());

      if (candidates.isEmpty()) {
        return fallbackToDb(targetStrike, isCe, symbol, series, currentDate);
      }

      if (targetStrike > atmStrike) {
        return candidates.stream()
          .max(Comparator.comparing(Instrument::getStrikePrice))
          .orElse(null);
      } else if (targetStrike < atmStrike) {
        return candidates.stream()
          .min(Comparator.comparing(Instrument::getStrikePrice))
          .orElse(null);
      } else {
        return candidates.stream()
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
