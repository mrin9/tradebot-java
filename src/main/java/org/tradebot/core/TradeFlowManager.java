package org.tradebot.core;

import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;
import org.tradebot.core.config.MarketConstants;
import org.tradebot.core.config.TradeConfig;
import org.tradebot.events.MarketTickEvent;
import org.tradebot.models.Candle;
import org.tradebot.models.StrategyConfig;
import org.tradebot.repository.MongoConnectionManager;
import org.tradebot.repository.StrategyConfigRepository;
import org.tradebot.services.CandleResamplingService;
import org.tradebot.services.ContractDiscoveryService;
import org.tradebot.services.IndicatorService;
import org.tradebot.services.PositionManager;
import org.tradebot.services.StrategyService;
import org.tradebot.services.WarmupService;
import org.tradebot.services.XtsMarketDataSocketClient;
import org.tradebot.services.order.MockOrderManager;
import org.tradebot.services.order.OrderManager;
import org.tradebot.services.order.PaperTradingOrderManager;
import org.tradebot.services.order.XtsOrderManager;
import org.tradebot.utils.SessionUtils;
import org.tradebot.utils.TradeFormatter;
import org.tradebot.xts.XtsSessionManager;

/**
 * Replaces the Python FundManager's structural wiring.
 * Responsible for setting up the active CE, PE, and SPOT instruments
 * and binding the dynamic Strategy Configuration.
 */
@ApplicationScoped
public class TradeFlowManager {

  private static final Logger LOG = Logger.getLogger(TradeFlowManager.class);

  @Inject
  ContractDiscoveryService discoveryService;

  @Inject
  StrategyService strategyService;

  @Inject
  PositionManager positionManager;

  @Inject
  StrategyConfigRepository strategyConfigRepository;

  @Inject
  IndicatorService indicatorService;

  @Inject
  WarmupService warmupService;

  @Inject
  TradeConfig tradeConfig;

  @Inject
  MarketConstants constants;

  @Inject
  XtsMarketDataSocketClient socketClient;

  @Inject
  CandleResamplingService resampler;

  @Inject
  XtsSessionManager xtsSessionManager;

  @Inject
  MongoConnectionManager mongoConnectionManager;

  @ConfigProperty(name = "tradebot.session.symbol", defaultValue = "NIFTY")
  String symbol;

  @ConfigProperty(name = "tradebot.session.series", defaultValue = "OPTIDX")
  String series;

  private volatile boolean isSessionInitialized;
  private volatile StrategyConfig currentConfig;
  private volatile List<Long> sessionGridIds = new ArrayList<>();

  public void setBacktestMode(boolean mode) {
    tradeConfig.setBacktestMode(mode);
    strategyService.setBacktestMode(mode);
    positionManager.setBacktestMode(mode);

    // Initialize order manager based on mode
    initializeOrderManager();
  }

  public void onStart(@Observes StartupEvent event) {
    LOG.info("Initializing TradeFlow Orchestrator...");
  }

  public synchronized void onMarketTick(@Observes MarketTickEvent event) {
    long instrumentId = event.tickData().getInstrumentId();

    // If session is not yet initialized, wait for the first SPOT tick to set it up
    if (!isSessionInitialized) {
      if (instrumentId == constants.getNiftyInstrumentId()) {
        double spotPrice = event.tickData().getClose();
        Instant tickTime = event.tickData().getTimestamp();
        ZonedDateTime zonedDateTime = tickTime.atZone(ZoneId.of(constants.getTimezone()));
        initializeSession(spotPrice, zonedDateTime.toLocalDate(), tickTime);
      }
      return;
    }

    // Session is live: flush CE/PE candles at the start of each new SPOT period
    if (instrumentId == constants.getNiftyInstrumentId()) {
      synchronized (this) {
        flushGridIfNewPeriod(event.tickData().getTimestamp());
      }
    }
  }

  private void flushGridIfNewPeriod(Instant timestamp) {
    long timestampSec = timestamp.getEpochSecond();
    int interval = currentConfig != null ? currentConfig.timeframeSeconds() : 300;
    long periodStart = (timestampSec / interval) * interval;
    for (Long instrumentId : sessionGridIds) {
      if (instrumentId != constants.getNiftyInstrumentId()) {
        resampler.flush(instrumentId, periodStart);
      }
    }
  }

  public synchronized void initializeSession(double spotPrice, LocalDate sessionDate, Instant startTime) {
    LOG.debugf("initializeSession called with spotPrice=%.2f, sessionDate=%s, startTime=%s (epoch: %d)",
      spotPrice, sessionDate, startTime, startTime.getEpochSecond());
    if (isSessionInitialized) {
      return;
    }

    String strategyId = tradeConfig.getStrategyId();
    String sessionId = SessionUtils.generateSessionId(strategyId, symbol);
    LOG.info(TradeFormatter.formatSessionStart(sessionId, strategyId, "java-bot"));

    // 1. Fetch Dynamic Strategy Config
    this.currentConfig = strategyConfigRepository.findByStrategyId(strategyId);
    if (currentConfig == null) {
      LOG.errorf("CRITICAL: Strategy definition for '%s' not found in MongoDB. Session abort.", strategyId);
      return;
    }

    // 2. Initialize bound services
    indicatorService.setConfig(this.currentConfig);
    resampler.setIntervalSeconds(this.currentConfig.timeframeSeconds());
    strategyService.setConfig(this.currentConfig);
    strategyService.setStrategy(strategyId);

    // 3. Grid Warmup & Subscription
    sessionGridIds = discoveryService.getDailyGridIds(spotPrice, symbol, series, sessionDate);
    LOG.infof("Resolved a daily grid of %d Option Contracts + SPOT for %s", sessionGridIds.size(), sessionDate);

    // Subscribe to the resolved grid immediately
    if (!tradeConfig.isBacktestMode()) {
      socketClient.subscribe(sessionGridIds);
    }

    for (Long instrumentId : sessionGridIds) {
      boolean isIndex = instrumentId == constants.getNiftyInstrumentId();
      List<Candle> history = warmupService.runWarmup(instrumentId, isIndex, startTime, 0);
      indicatorService.primeInstrument(instrumentId, history);
    }

    // 4. Bind Environment to StrategyService
    strategyService.setSessionEnv(symbol, series, sessionDate);
    strategyService.setSpotInstrumentId(constants.getNiftyInstrumentId());

    // 5. Initialize Order Manager (if not already done by setBacktestMode)
    if (positionManager.getOrderManager() == null) {
      initializeOrderManager();
    }

    isSessionInitialized = true;
    LOG.info("Session Successfully Initialized and bound to StrategyEngine.");
  }

  public synchronized void resetSession() {
    this.isSessionInitialized = false;
  }

  /**
   * Initializes the appropriate OrderManager based on current mode:
   * - Backtest → PaperTradingOrderManager (instant fill at signal price)
   * - Papertrade → MockOrderManager (MongoDB persistence, XTS API simulation)
   * - Live → XtsOrderManager (real XTS Interactive API)
   */
  private void initializeOrderManager() {
    OrderManager orderManager;

    if (tradeConfig.isBacktestMode()) {
      orderManager = new PaperTradingOrderManager();
      LOG.info("📋 Using PaperTradingOrderManager (Backtest)");
    } else if (tradeConfig.isPapertrade()) {
      var collection = mongoConnectionManager.getDatabase().getCollection("mock_api");
      orderManager = new MockOrderManager(
        collection,
        "MOCK",
        "NSEFO",
        tradeConfig.isMockSimulateMarginRejection(),
        tradeConfig.getMockAvailableMargin(),
        constants.getNiftyLotSize(),
        null // fetchQuoteFn — could wire XTS quote API here later
      );
      LOG.info("📡 Using MockOrderManager (Papertrade Mode)");
    } else {
      var interactiveClient = xtsSessionManager.getInteractiveClient();
      orderManager = new XtsOrderManager(interactiveClient, "NSEFO");
      LOG.warn("⚠️ Using XtsOrderManager (REAL MONEY MODE)");
    }

    positionManager.setOrderManager(orderManager);
  }
}
