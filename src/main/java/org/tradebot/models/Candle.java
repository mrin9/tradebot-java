package org.tradebot.models;

import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Represents a finalized resampled candle.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class Candle {

  private long instrumentId;
  private Instant timestamp;
  private double open;
  private double high;
  private double low;
  private double close;
  private long volume;
  private boolean isFinal;
}
