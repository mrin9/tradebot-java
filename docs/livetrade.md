# Live Trading Overview

Live trading in Tradebot-Java uses real-time market data from the XTS API to execute trading strategies.

## Data Flow

1. **Market Data**: `XtsMarketDataSocketClient` connects to the XTS Socket.io server and receives real-time ticks.
2. **Orchestration**: `TradeFlowManager` receives these ticks and, if the session is not yet initialized, bootstraps the session (contract discovery, indicator priming) using the first available SPOT price.
3. **Indicator Calculation**: `IndicatorService` updates technical indicators as new candles are resampled and finished.
4. **Strategy Execution**: `StrategyService` evaluates signals at the end of every candle timeframe and publishes `SignalEvent`s.
5. **Trade Management**: `PositionManager` listens for signals, executes trades, and manages active positions (SL, TP, TSL, BE).
6. **Persistence**: `TradeRepository` saves every trade event (Entry, Target Hit, Exit, etc.) to MongoDB.

## Storage

All live trade events are saved to the MongoDB collection specified by `market.papertrade-collection` (default: `papertrades`). You can monitor this collection for real-time trade updates and post-trade analysis.

## How to Run

### Run via Maven (development)

```bash
mvn quarkus:dev -Dquarkus.args="live"
```

### Run from built JAR (production)

```bash
java -jar target/quarkus-app/quarkus-run.jar live
```

## Options

| Option                    | Description                                                   | Default                |
|---------------------------|---------------------------------------------------------------|------------------------|
| `--strategy-id`           | Strategy ID to execute                                        | `triple-confirmation`  |
| `--strike-selection`      | Strike selection (ATM/ITM/OTM)                                | `ATM`                  |
| `--budget`                | Initial budget (e.g., `200000-inr` or `10-lots`)              | `200000.0`             |
| `--sl`                    | Stop loss percentage (%)                                      | `2.0`                  |
| `--targets`               | Target percentages (%) (comma-separated)                      | `2.0,5.0,10.0`         |
| `--use-be`                | Enable Break-Even logic (triggers after first target hit)     | `true`                 |
| `--tsl-id`                | Trailing Stop Loss indicator (e.g., `trade-ema-5`)            | `trade-ema-5`          |
| `--tsl`                   | TSL distance (percentage)                                     | `0.0`                  |
| `--invest-mode`           | Investment mode (`fixed` or `compound`)                       | `fixed`                |
| `--log-active-indicator`  | Dump indicator and OHLC data to CSV on every entry            | `true`                 |

## Examples

**Standard Live Run (with default settings):**

```bash
mvn quarkus:dev -Dquarkus.args="live"
```

**Custom Risk and Budget (using Lot-based budget):**

```bash
mvn quarkus:dev -Dquarkus.args="live --strategy-id triple-confirmation --budget 10-lots --sl 1.5 --targets 2.0,5.0 --tsl 0.5"
```

**Diagnostic Mode (with verbose indicator logging):**

```bash
mvn quarkus:dev -Dquarkus.args="live --log-active-indicator"
```

## Related Files

- [TradeFlowManager.java](../src/main/java/org/tradebot/core/TradeFlowManager.java) — Core orchestrator
- [PositionManager.java](../src/main/java/org/tradebot/services/PositionManager.java) — Position and risk management
- [XtsMarketDataSocketClient.java](../src/main/java/org/tradebot/services/XtsMarketDataSocketClient.java) — Socket.io client
- [TradeRepository.java](../src/main/java/org/tradebot/repository/TradeRepository.java) — Data persistence
