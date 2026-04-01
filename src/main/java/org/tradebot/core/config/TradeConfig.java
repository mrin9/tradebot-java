package org.tradebot.core.config;

import jakarta.enterprise.context.ApplicationScoped;
import java.util.List;
import lombok.Getter;
import lombok.Setter;
import org.eclipse.microprofile.config.inject.ConfigProperty;

@Setter
@Getter
@ApplicationScoped
public class TradeConfig {

  public enum BudgetMode {
    INR, LOTS
  }

  @ConfigProperty(name = "tradebot.strategy.budget-mode", defaultValue = "INR")
  BudgetMode budgetMode = BudgetMode.INR;

  @ConfigProperty(name = "tradebot.risk.sl-pct", defaultValue = "2.0")
  double slPct;

  @ConfigProperty(name = "tradebot.risk.target-pct", defaultValue = "2.0,5.0,10.0")
  List<Double> targetPct;

  @ConfigProperty(name = "tradebot.risk.pyramid-steps", defaultValue = "100")
  List<Integer> pyramidSteps;

  @ConfigProperty(name = "tradebot.risk.pyramid-confirm-pts", defaultValue = "10.0")
  double pyramidConfirmPts;

  @ConfigProperty(name = "tradebot.risk.use-be", defaultValue = "true")
  boolean useBe;

  @ConfigProperty(name = "tradebot.risk.total-quantity", defaultValue = "100")
  int totalQuantity;

  @ConfigProperty(name = "tradebot.strategy.id", defaultValue = "triple-confirmation")
  String strategyId;

  @ConfigProperty(name = "tradebot.strategy.strike-selection", defaultValue = "ATM")
  String strikeSelection;

  @ConfigProperty(name = "tradebot.strategy.budget", defaultValue = "200000.0")
  double budget;

  @ConfigProperty(name = "tradebot.risk.tsl-pct", defaultValue = "0.0")
  double tslPct;

  @ConfigProperty(name = "tradebot.risk.tsl-id", defaultValue = "trade-ema-5")
  String tslId;

  @ConfigProperty(name = "tradebot.strategy.invest-mode", defaultValue = "fixed")
  String investMode;

  @ConfigProperty(name = "tradebot.strategy.trade-start-time", defaultValue = "09:20:00")
  String tradeStartTime;

  @ConfigProperty(name = "tradebot.strategy.verbose", defaultValue = "false")
  boolean verbose;

  @ConfigProperty(name = "tradebot.record.paper-trade", defaultValue = "true")
  boolean recordPaperTrade;

  @ConfigProperty(name = "tradebot.strategy.log-active-indicator", defaultValue = "true")
  boolean logActiveIndicator;

  @ConfigProperty(name = "tradebot.strategy.price-source", defaultValue = "open")
  String priceSource;

  @Setter
  @Getter
  private boolean backtestMode;

}
