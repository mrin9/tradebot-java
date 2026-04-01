package org.tradebot.dto;

import java.util.List;

/**
 * Simplified instrument DTO for list views and API responses.
 */
public record InstrumentDto(
    long instrumentId,
    String symbol,
    String description,
    String instrumentType,
    List<String> activeDates,
    String referenceDate
) {
    public InstrumentDto {
        activeDates = (activeDates != null) ? List.copyOf(activeDates) : List.of();
    }
}
