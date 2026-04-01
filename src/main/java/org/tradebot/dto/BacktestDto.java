package org.tradebot.dto;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.tradebot.models.StrategyConfig;

/**
 * Data Transfer Objects for Backtest API and persistence.
 */
public class BacktestDto {

    public record Session(
        String sessionId,
        Object config,
        String status,
        Summary summary,
        List<InstrumentRef> instrumentsTraded,
        List<TradeCycle> tradeCycles,
        Map<String, Double> dailyPnl,
        Instant createdAt,
        Instant updatedAt
    ) {
        public Session {
            instrumentsTraded = (instrumentsTraded != null) ? List.copyOf(instrumentsTraded) : List.of();
            tradeCycles = (tradeCycles != null) ? List.copyOf(tradeCycles) : List.of();
        }
    }

    public record Summary(
        double initialCapital,
        double finalCapital,
        double totalPnl,
        double roi,
        int tradeCount,
        int niftyLotSize
    ) {}

    public record InstrumentRef(
        String symbol,
        String description
    ) {}

    public record TradeCycle(
        String cycleId,
        String symbol,
        String description,
        double stopLossPrice,
        double cyclePnl,
        TradeEvent entry,
        List<TargetHit> targets,
        TradeEvent exit,
        String status
    ) {
        public TradeCycle {
            targets = (targets != null) ? Collections.unmodifiableList(new ArrayList<>(targets)) : Collections.emptyList();
        }
    }

    public record TradeEvent(
        Instant time,
        double price,
        int quantity,
        String signal,
        double niftyPrice,
        boolean isContinuity,
        String reason,
        String reasonDescription,
        double actionPnl
    ) {}

    public record TargetHit(
        int step,
        Instant time,
        double price,
        int quantity,
        double actionPnl,
        double niftyPrice,
        String transaction
    ) {}
}
