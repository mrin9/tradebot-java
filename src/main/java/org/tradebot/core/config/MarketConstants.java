package org.tradebot.core.config;

import jakarta.enterprise.context.ApplicationScoped;
import lombok.Getter;
import org.eclipse.microprofile.config.inject.ConfigProperty;

@Getter
@ApplicationScoped
public class MarketConstants {

  @ConfigProperty(name = "tradebot.market.timezone", defaultValue = "Asia/Kolkata")
  String timezone;

  @ConfigProperty(name = "tradebot.market.nifty.exchange-segment", defaultValue = "1")
  int niftyExchangeSegment;

  @ConfigProperty(name = "tradebot.market.nifty.instrument-id", defaultValue = "26000")
  long niftyInstrumentId;

  @ConfigProperty(name = "tradebot.market.nifty.lot-size", defaultValue = "65")
  int niftyLotSize;

  @ConfigProperty(name = "tradebot.market.nifty.strike-step", defaultValue = "50")
  int niftyStrikeStep;

  @ConfigProperty(name = "XTS_TIME_OFFSET", defaultValue = "19800")
  long xtsTimeOffset;

  @ConfigProperty(name = "tradebot.collection.master", defaultValue = "instrument_master")
  String masterCollection;

  @ConfigProperty(name = "tradebot.collection.nifty.candles", defaultValue = "nifty_candle")
  String niftyCandleCollection;

  @ConfigProperty(name = "tradebot.collection.options.candles", defaultValue = "options_candle")
  String optionsCandleCollection;

  @ConfigProperty(name = "tradebot.collection.livetrade", defaultValue = "livetrade")
  String livetradeCollection;

  @ConfigProperty(name = "tradebot.collection.backtest", defaultValue = "backtest")
  String backtestCollection;


  @ConfigProperty(name = "tradebot.collection.strategy-indicator", defaultValue = "strategy_indicator")
  String strategyIndicatorCollection;

  @ConfigProperty(name = "tradebot.collection.papertrade", defaultValue = "papertrade")
  String papertradeCollection;

  @ConfigProperty(name = "tradebot.collection.active-contract", defaultValue = "active_contract")
  String activeContractCollection;

  // Getters
  @ConfigProperty(name = "tradebot.market.warmup-candles", defaultValue = "1500")
  int warmupCandles;

  @ConfigProperty(name = "tradebot.grid.strike-count", defaultValue = "20")
  int strikeCount;

}
