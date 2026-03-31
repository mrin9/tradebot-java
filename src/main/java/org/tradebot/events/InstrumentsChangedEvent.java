package org.tradebot.events;

import java.time.Instant;
import java.util.Map;
import org.tradebot.models.Instrument;

public record InstrumentsChangedEvent(Instant timestamp, Map<String, Instrument> instruments, double currentSpot,
                                      double prevSpot, double atmStrike) {
}
