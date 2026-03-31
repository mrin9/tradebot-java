# Backtest Overview

1. **Data Flow**:
   ```
   CommandLineRunner → BacktestService → DataIngestionService → TradeFlowManager → Strategy Execution
   ```

## How to Run

### Run via Maven (development)

```bash
mvn quarkus:dev -Dquarkus.args="backtest --start 2026-03-17"
```

### Run from built JAR (production/testing)

```bash
mvn package
java -jar target/quarkus-app/quarkus-run.jar backtest --start 2026-03-17
```

### Options

| Option               | Description                                                       | Default                    |
|----------------------|-------------------------------------------------------------------|----------------------------|
| `--start`, `-s`      | Start date (YYYY-MM-DD)                                           | **required**               |
| `--end`, `-e`        | End date (YYYY-MM-DD). If omitted, runs full day for start date.  | *same as start*            |
| `--sl`               | Stop loss percentage (%)                                          | `2.0`                      |
| `--targets`          | Target percentages (%) (comma-separated)                          | `2.0,5.0,10.0`             |
| `--strategy-id`      | Strategy ID                                                       | `triple-confirmation`      |
| `--strike-selection` | Strike selection (ATM/ITM/OTM)                                    | `ATM`                      |
| `--budget`           | Initial budget (e.g., `200000-inr` or `10-lots`)                  | `200000.0`                 |
| `--use-be`           | Enable Break-Even logic (triggers after first target hit)         | `true`                     |
| `--tsl-id`           | Trailing Stop Loss indicator (e.g., `trade-ema-5`)                | `trade-ema-5`              |
| `--tsl`              | TSL distance (percentage)                                         | `0.0`                      |
| `--invest-mode`      | Investment mode (`fixed` or `compound`)                           | `fixed`                    |
| `--verbose`          | Enable verbose indicator and warmup logs                          | `false`                    |

### Examples

**Minimal (full-day backtest for one date):**

```bash
mvn quarkus:dev -Dquarkus.args="backtest --start 2026-03-24"
```

**Full options example (with TSL, BE, and Budget in Lots):**

```bash
mvn quarkus:dev -Dquarkus.args="backtest --start 2026-03-23 --end 2026-03-25 \
  --sl 1.5 --targets 2.0,5.0,8.0 --strategy-id triple-confirmation \
  --strike-selection ATM --budget 3-lots \
  --use-be --tsl-id trade-ema-5 --tsl 1.0 \
  --invest-mode compound --verbose"
```

## Supported Indicators

The Java tradebot supports a wide range of indicators via `ta4j`. You can configure these in your strategy or pass them
via CLI for TSL. Indicators support a shorthand notation: `type-param1-param2-...`.

| Indicator           | Shorthand Example | Parameters               |
|---------------------|-------------------|--------------------------|
| **EMA**             | `ema-5`           | `period`                 |
| **SMA**             | `sma-20`          | `period`                 |
| **RSI**             | `rsi-14`          | `period`                 |
| **ATR**             | `atr-14`          | `period`                 |
| **MACD**            | `macd-12-26-9`    | `fast`, `slow`, `signal` |
| **Bollinger Bands** | `bbands-20-2`     | `period`, `deviation`    |
| **Supertrend**      | `supertrend-10-3` | `period`, `multiplier`   |
| **VWAP**            | `vwap-14`         | `period`                 |
| **OBV**             | `obv`             | No parameters            |

**Note**: Indicators automatically generate `-prev` snapshots (e.g., `ema-5-prev`) and specialized values like
`macd-12-26-9-signal`, `bbands-20-2-upper`, etc., which are passed directly to your strategy logic.

## VirtualTick's Role

`VirtualTick` is a lightweight immutable data structure (Java Record) that represents **individual price ticks during
simulation**. It has 4 properties:

```java
public record VirtualTick(
    long timestamp,
    long instrumentId,
    double price,
    int priority
) {}
```

**Field Descriptions:**

- **timestamp**: The epoch second when this tick occurred
- **instrumentId**: Which instrument (NIFTY spot, CE call option, PE put option)
- **price**: The price at this tick
- **priority**: Execution order (0=Options processed first, 1=Spot processed second). This ensures realistic market
  event ordering when multiple instruments have ticks at the same timestamp.

## How Simulation Works

### 1. Load Historical Candles

`BacktestService.runBacktest()` reads 1-minute candles from MongoDB for:

- NIFTY (Spot index)
- Options (Call and Put options)

### 2. Explode Candles to Ticks

Each 1-minute candle is expanded into 4 `VirtualTick` objects to simulate intra-minute price movement:

- **t=0s**: Opens at candle's OPEN price
- **t=15s**: Moves to candle's HIGH
- **t=30s**: Moves to candle's LOW
- **t=59s**: Closes at candle's CLOSE price

This explosion creates a realistic gradual price transition instead of jumping directly from open to close.

### 3. Priority Queue Sorting

All `VirtualTick` objects are stored in a `PriorityQueue` sorted by:

- **Primary**: Timestamp (chronological order)
- **Secondary**: Priority (Options=0 before Spot=1)

This ensures:

- Events are replayed in correct chronological order
- When multiple instruments have ticks at the same second, options are processed before spot
- Realistic market event ordering is maintained

### 4. Replay Mechanism

Ticks are polled from the priority queue one-by-one and fed to `DataIngestionService.processRawTick()`, which:

- **Drift Detection**: Checks if SPOT price drifts from expected levels (triggers alerts/recalibration)
- **Real-time Risk Checks**: Updates stop-loss (SL) and take-profit (TP) monitoring
- **Event Publishing**: Fires `MarketTickEvent` for observers (resamplers, strategy engine)
- **Candle Resampling**: Reconstructs candles at desired timeframes (e.g., 5-min from 1-min ticks)
- **Position P&L**: Updates live P&L on open positions

## Example: Candle Explosion

**Input: 1-minute NIFTY candle**

```
OHLC = [100, 105, 98, 102]  (at timestamp = 1000)
```

**Output: 4 VirtualTicks generated**

```
VirtualTick(timestamp=941,  instrumentId=NIFTY, price=100, priority=1)  // 0s - Open
VirtualTick(timestamp=956,  instrumentId=NIFTY, price=105, priority=1)  // 15s - High
VirtualTick(timestamp=971,  instrumentId=NIFTY, price=98,  priority=1)  // 30s - Low
VirtualTick(timestamp=1000, instrumentId=NIFTY, price=102, priority=1)  // 59s - Close
```

## Real-World Use Case

Consider a 5-minute backtest from 9:15 AM to 3:30 PM:

1. Load all 1-min candles for that date from MongoDB (~400 candles for NIFTY + 400 for CE + 400 for PE = 1200 documents)
2. Explode each candle into 4 ticks = **4,800 virtual ticks total**
3. Sort all 4,800 ticks chronologically with priority ordering
4. Replay each tick through your strategy logic:
    - Update indicators
    - Check entry signals
    - Manage existing positions
    - Check stop-loss/take-profit levels
5. Capture final P&L, trade statistics, win rate, etc.

This tick-by-tick replay creates a realistic backtesting environment that closely mimics live trading behavior.

## Related Files

- [BacktestService.java](../src/main/java/org/tradebot/services/BacktestService.java) — Orchestrates simulation
- [VirtualTick.java](../src/main/java/org/tradebot/models/VirtualTick.java) — Tick data structure
- [DataIngestionService.java](../src/main/java/org/tradebot/services/DataIngestionService.java) — Processes ticks
- [CommandLineRunner.java](../src/main/java/org/tradebot/core/CommandLineRunner.java) — CLI interface for backtest
  command
