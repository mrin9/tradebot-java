package org.tradebot.core;

import io.quarkus.picocli.runtime.annotations.TopCommand;
import jakarta.inject.Inject;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import org.jboss.logging.Logger;
import org.tradebot.core.config.MarketConstants;
import org.tradebot.core.config.TradeConfig;
import org.tradebot.models.Position;
import org.tradebot.repository.BacktestRepository;
import org.tradebot.services.AnalysisService;
import org.tradebot.services.BacktestService;
import org.tradebot.services.DataSyncService;
import org.tradebot.services.PositionManager;
import org.tradebot.services.XtsMarketDataSocketClient;
import org.tradebot.utils.SessionUtils;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

@TopCommand
@Command(name = "tradebot", mixinStandardHelpOptions = true, subcommands = {
  CommandLineRunner.BacktestCommand.class,
  CommandLineRunner.LiveCommand.class,
  CommandLineRunner.SyncMasterCommand.class,
  CommandLineRunner.SyncHistoryCommand.class,
  CommandLineRunner.AgeOutCommand.class,
  CommandLineRunner.DebugSocketCommand.class,
  CommandLineRunner.AnalyzeCommand.class
})
public class CommandLineRunner implements Runnable {

  private static final Logger LOG = Logger.getLogger(CommandLineRunner.class);

  @Override
  public void run() {
    LOG.info("🚀 Tradebot Java API Server is running...");
    LOG.info("No CLI subcommand specified. Listening for REST API requests.");
  }

  /**
   * Applies optional CLI overrides to the runtime TradeConfig.
   * Shared by BacktestCommand and LiveCommand to avoid duplication.
   */
  private static void applyCliOverrides(
    TradeConfig config,
    String strategyId, String strike, String budget,
    Double sl, String targets, Boolean useBe,
    String tslId, Double tsl, String investMode,
    Boolean logActiveIndicator, String priceSource) {
    if (priceSource != null) {
      config.setPriceSource(priceSource);
    }
    if (strategyId != null) {
      config.setStrategyId(strategyId);
    }
    if (strike != null) {
      config.setStrikeSelection(strike);
    }
    if (budget != null && !budget.isBlank()) {
      String budgetVal = budget.toLowerCase();
      if (budgetVal.endsWith("-inr")) {
        config.setBudget(Double.parseDouble(budgetVal.replace("-inr", "").trim()));
        config.setBudgetMode(TradeConfig.BudgetMode.INR);
      } else if (budgetVal.endsWith("-lots")) {
        config.setTotalQuantity(Integer.parseInt(budgetVal.replace("-lots", "").trim()));
        config.setBudgetMode(TradeConfig.BudgetMode.LOTS);
      } else if (budgetVal.endsWith("-lot")) {
        config.setTotalQuantity(Integer.parseInt(budgetVal.replace("-lot", "").trim()));
        config.setBudgetMode(TradeConfig.BudgetMode.LOTS);
      } else {
        // Fallback to numeric if no suffix (assuming INR for backward compatibility or error)
        try {
          config.setBudget(Double.parseDouble(budgetVal.trim()));
          config.setBudgetMode(TradeConfig.BudgetMode.INR);
        } catch (NumberFormatException e) {
          throw new IllegalArgumentException("Invalid budget format: " + budget + ". Use 200000-inr or 10-lots");
        }
      }
    }
    if (sl != null) {
      config.setSlPct(sl);
    }
    if (useBe != null) {
      config.setUseBe(useBe);
    }
    if (tslId != null) {
      config.setTslId(tslId);
    }
    if (tsl != null) {
      config.setTslPct(tsl);
    }
    if (investMode != null) {
      config.setInvestMode(investMode);
    }
    if (logActiveIndicator != null) {
      config.setLogActiveIndicator(logActiveIndicator);
    }
    if (targets != null && !targets.isBlank()) {
      List<Double> targetList = new ArrayList<>();
      for (String t : targets.split(",")) {
        targetList.add(Double.parseDouble(t.trim()));
      }
      config.setTargetPct(targetList);
    }
  }

  @Command(name = "backtest", description = "Run backtest in DB mode")
  public static class BacktestCommand implements Runnable {
    private static final Logger LOG = Logger.getLogger(BacktestCommand.class);

    @Inject
    BacktestService backtestService;

    @Inject
    TradeConfig config;

    @Inject
    MarketConstants constants;

    @Option(names = {"-s", "--start"}, description = "Start date (YYYY-MM-DD)", required = true)
    String startDate;

    @Option(names = {"-e", "--end"}, description = "End date (YYYY-MM-DD). If omitted, runs full day (00:00–23:59:59) for start date.")
    String endDate;

    @Option(names = {"--sl"}, description = "Stop Loss points")
    Double sl;

    @Option(names = {"--targets"}, description = "Target points (comma separated)")
    String targets;

    @Option(names = {"--strategy-id"}, description = "Strategy ID")
    String strategyId;

    @Option(names = {"--strike-selection"}, description = "Strike (ATM, ITM, OTM)")
    String strike;

    @Option(names = {"--budget"}, description = "Initial Budget (e.g., 200000-inr or 10-lots)")
    String budget;

    @Option(names = {"--use-be"}, description = "Use Breakeven")
    Boolean useBe;

    @Option(names = {"--tsl-id"}, description = "Trailing SL Indicator ID")
    String tslId;

    @Option(names = {"--tsl"}, description = "Trailing SL percentage")
    Double tsl;

    @Option(names = {"--invest-mode"}, description = "Investment Mode (fixed, compound)")
    String investMode;

    @Option(names = {"--verbose"}, description = "Enable verbose indicator and warmup logs")
    Boolean verbose;

    @Option(names = {"--price-source"}, description = "Price source (open, close)")
    String priceSource;

    @Inject
    PositionManager positionManager;

    @Inject
    BacktestRepository backtestRepository;

    @Inject
    org.tradebot.repository.StrategyConfigRepository strategyConfigRepository;

    @Override
    public void run() {
      String effectiveEnd = endDate == null || endDate.isBlank() ? startDate : endDate;

      // Apply CLI Overrides only if provided
      applyCliOverrides(config, strategyId, strike, budget, sl, targets, useBe, tslId, tsl, investMode, null, priceSource);

      String actualStrategyId = config.getStrategyId() != null ? config.getStrategyId() : "unknown";
      String sessionId = SessionUtils.generateSessionId(actualStrategyId, "backtest");
      positionManager.clearStateForTesting();

      LOG.infof("Starting Backtest [%s] from %s to %s", sessionId, startDate, effectiveEnd);
      if (verbose != null) {
        config.setVerbose(verbose);
      }

      config.setRecordPaperTrade(false); // Backtest mode
      positionManager.setSessionId(sessionId);

      DateTimeFormatter dtf = DateTimeFormatter.ofPattern("yyyy-MM-dd");
      LocalDate startLocal = LocalDate.parse(startDate, dtf);
      LocalDate endLocal = endDate == null || endDate.isBlank()
        ? startLocal
        : LocalDate.parse(endDate, dtf);

      ZoneId zone = ZoneId.of(constants.getTimezone());
      Instant start = startLocal.atStartOfDay(zone).toInstant();
      Instant end = endDate == null || endDate.isBlank()
        ? endLocal.atTime(23, 59, 59).atZone(zone).toInstant()
        : endLocal.atTime(15, 30).atZone(zone).toInstant();

      java.util.Map<String, Double> dailyPnl = backtestService.runBacktest(start, end);

      // Save Summary
      List<Position> history = positionManager.getTradesHistory();
      double totalPnL = history.stream().mapToDouble(Position::getRealizedPnl).sum();

      org.bson.Document strategyDoc = strategyConfigRepository.findDocumentByStrategyId(config.getStrategyId());
      if (strategyDoc == null) {
        strategyDoc = new org.bson.Document("strategyId", config.getStrategyId());
      }
      // Clean up old fields
      strategyDoc.remove("timeframe");
      strategyDoc.remove("timeframe_seconds");

      // Format budget as string (e.g., 200000-inr or 10-lots)
      String budgetStr = config.getBudgetMode() == TradeConfig.BudgetMode.LOTS
        ? config.getTotalQuantity() + "-lots"
        : (int) config.getBudget() + "-inr";

      // Merge runtime config (CAMEL CASE)
      strategyDoc.append("budget", budgetStr)
                 .append("startDate", startDate)
                 .append("endDate", effectiveEnd)
                 .append("slPct", config.getSlPct())
                 .append("targets", config.getTargetPct())
                 .append("tslId", config.getTslId())
                 .append("tslPct", config.getTslPct())
                 .append("investMode", config.getInvestMode())
                 .append("useBe", config.isUseBe())
                 .append("strikeSelection", config.getStrikeSelection())
                 .append("pyramidSteps", config.getPyramidSteps())
                 .append("pyramidConfirm", config.getPyramidConfirmPts())
                 .append("timeframeSeconds", 180)
                 .append("niftyLotSize", constants.getNiftyLotSize())
                 .append("priceSource", config.getPriceSource())
                 .append("indicators", strategyConfigRepository.getIndicatorStrings(config.getStrategyId()));

      backtestRepository.saveSessionSummary(sessionId, history, totalPnL, config.getBudget(), strategyDoc, dailyPnl);
      LOG.infof("✅ Session Summary saved for %s in backtest (%d cycles) | Total PnL: %,.2f",
        sessionId, history.size(), totalPnL);
    }
  }

  @Command(name = "live", description = "Run live trading")
  public static class LiveCommand implements Runnable {
    private static final Logger LOG = Logger.getLogger(LiveCommand.class);

    @Inject
    XtsMarketDataSocketClient socketClient;

    @Inject
    TradeConfig config;

    @Inject
    MarketConstants constants;

    @Option(names = {"--strategy-id"}, description = "Strategy ID")
    String strategyId;

    @Option(names = {"--strike-selection"}, description = "Strike (ATM, ITM, OTM)")
    String strike;

    @Option(names = {"--budget"}, description = "Initial Budget (e.g., 200000-inr or 10-lots)")
    String budget;

    @Option(names = {"--sl"}, description = "Stop Loss points")
    Double sl;

    @Option(names = {"--targets"}, description = "Target points (comma separated)")
    String targets;

    @Option(names = {"--use-be"}, description = "Use Breakeven")
    Boolean useBe;

    @Option(names = {"--tsl-id"}, description = "Trailing SL Indicator ID")
    String tslId;

    @Option(names = {"--tsl"}, description = "Trailing SL percentage")
    Double tsl;

    @Option(names = {"--invest-mode"}, description = "Investment Mode (fixed, compound)")
    String investMode;

    @Option(names = {"--log-active-indicator"}, description = "Dump indicators and OHLC on trade entry")
    Boolean logActiveIndicator;

    @Option(names = {"--price-source"}, description = "Price source (open, close)")
    String priceSource;

    @Option(names = {"--papertrade"}, description = "Paper trade mode (default: true). Set to false for REAL money trading.", defaultValue = "true")
    Boolean papertrade;

    @Override
    public void run() {
      LOG.info("Starting Live Trading Engine...");

      // Apply papertrade flag FIRST (controls order manager selection)
      if (papertrade != null) {
        config.setPapertrade(papertrade);
      }
      LOG.infof("📋 Paper Trade Mode: %s", config.isPapertrade() ? "ON (Mock Orders)" : "OFF (REAL ORDERS)");

      // Apply CLI Overrides only if provided
      applyCliOverrides(config, strategyId, strike, budget, sl, targets, useBe, tslId, tsl, investMode, logActiveIndicator, priceSource);

      // 🟢 CRITICAL: Subscribe to Nifty Spot to bootstrap the session setup
      socketClient.subscribe(List.of(
        constants.getNiftyInstrumentId()
      ));

      socketClient.connect();

      // Keep the application running
      try {
        Thread.currentThread().join();
      } catch (InterruptedException e) {
        LOG.error("Live Trading interrupted", e);
        Thread.currentThread().interrupt();
      }
    }
  }

  @Command(name = "sync-master", description = "Sync instrument master data from XTS")
  public static class SyncMasterCommand implements Runnable {
    @Inject
    DataSyncService syncService;

    @Override
    public void run() {
      syncService.updateMasterData();
    }
  }

  @Command(name = "sync-history", description = "Sync historical OHLC data")
  public static class SyncHistoryCommand implements Runnable {
    @Inject
    DataSyncService syncService;

    @Inject
    MarketConstants constants;

    @Option(names = {"-i", "--instrument"}, description = "Instrument ID (default: Nifty ID)")
    Long instrumentId;

    @Option(names = {"-s", "--start"}, description = "Start date (YYYY-MM-DD)", required = true)
    String startDate;

    @Option(names = {"-e", "--end"}, description = "End date (YYYY-MM-DD)", required = true)
    String endDate;

    @Option(names = {"--index"}, description = "Is index instrument")
    boolean isIndex;

    @Override
    public void run() {
      if (instrumentId == null) {
        instrumentId = constants.getNiftyInstrumentId();
      }

      DateTimeFormatter dtf = DateTimeFormatter.ofPattern("yyyy-MM-dd");
      ZoneId zone = ZoneId.of(constants.getTimezone());
      ZonedDateTime start = LocalDate.parse(startDate, dtf).atStartOfDay(zone);
      ZonedDateTime end = LocalDate.parse(endDate, dtf).atTime(23, 59, 59).atZone(zone);

      if (instrumentId == constants.getNiftyInstrumentId()) {
        isIndex = true;
      }
      syncService.syncHistory(instrumentId, start, end, isIndex);
    }
  }

  @Command(name = "age-out", description = "Prune old historical data")
  public static class AgeOutCommand implements Runnable {
    @Inject
    DataSyncService syncService;

    @Option(names = {"--days"}, description = "Delete data older than X days", defaultValue = "30")
    int days;

    @Override
    public void run() {
      syncService.ageOut(days);
    }
  }

  @Command(name = "debug-socket", description = "Standalone XTS Market Data Socket Debugger")
  public static class DebugSocketCommand implements Runnable {
    private static final Logger LOG = Logger.getLogger(DebugSocketCommand.class);

    @Inject
    XtsMarketDataSocketClient socketClient;

    @Option(names = {"--print-mode"}, defaultValue = "all", description = "Control message printing (all, none, reduced)")
    String printMode;

    @Override
    public void run() {
      LOG.info("🚀 Starting Standalone XTS Socket Debugger...");
      socketClient.debugConnect(printMode);

      // Keep application alive
      try {
        Thread.currentThread().join();
      } catch (InterruptedException e) {
        LOG.error("Debugger interrupted", e);
      }
    }
  }

  @Command(name = "analyze", description = "EMA Crossover Calculator")
  public static class AnalyzeCommand implements Runnable {

    @Inject
    AnalysisService analysisService;

    @Option(names = {"-i", "--instrument"}, description = "Instrument description (e.g., NIFTY2630225400CE)", required = true)
    String instrument;

    @Option(names = {"-d", "--date"}, description = "Date (YYYY-MM-DD)", required = true)
    String date;

    @Option(names = {"-c", "--crossover"}, description = "Crossover (e.g., EMA-5-21)", defaultValue = "EMA-5-21")
    String crossover;

    @Option(names = {"-t", "--timeframe"}, description = "Timeframe in seconds", defaultValue = "180")
    int timeframe;

    @Option(names = {"-w", "--warmup"}, description = "Warmup candles", defaultValue = "100")
    int warmup;

    @Override
    public void run() {
      analysisService.analyzeCrossovers(instrument, date, crossover, timeframe, warmup);
    }
  }
}
