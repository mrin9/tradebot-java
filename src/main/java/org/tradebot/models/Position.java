package org.tradebot.models;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import lombok.Getter;
import lombok.Setter;
import org.tradebot.models.enums.SignalType;

@Getter
@Setter
public class Position {

  private String id;
  private long instrumentId;
  private String displaySymbol;
  private SignalType intent;
  private double entryPrice;
  private int initialQuantity;
  private int remainingQuantity;
  private double slPrice;
  private double initialSlPrice;
  private List<Double> targetPrices;
  private String status;

  private Instant entryTime;
  private double currentPrice;
  private double highestPrice;
  private double lowestPrice;

  private int achievedTargets;
  private double realizedPnl = 0.0;
  private double unrealizedPnl = 0.0;

  private int pyramidStep;
  private int totalIntendedQuantity;
  private boolean isContinuity;

  private String cycleId;
  private List<TargetHit> targetHits;
  private ExitInfo exitInfo;
  private double entryNiftyPrice = 0.0;

  // Default constructor
  public Position() {
    this.targetPrices = new ArrayList<>();
    this.targetHits = new ArrayList<>();
  }

  public void initTrackingFields() {
    this.remainingQuantity = this.initialQuantity;
    this.highestPrice = this.entryPrice;
    this.lowestPrice = this.entryPrice;
    this.currentPrice = this.entryPrice;
  }

  public String getDirection() {
    if (intent == null) {
      return null;
    }
    return intent == SignalType.LONG ? "LONG" : "SHORT";
  }

  // Helper bounds checker
  public void updateExtremes(double high, double low) {
    if (high > this.highestPrice) {
      this.highestPrice = high;
    }
    if (low < this.lowestPrice) {
      this.lowestPrice = low;
    }
  }

  public record TargetHit(
    int step,
    Instant time,
    double price,
    int quantity,
    double actionPnl,
    double niftyPrice,
    String msg
  ) {}

  public record ExitInfo(
    Instant time,
    double price,
    int quantity,
    double actionPnl,
    String reason,
    String reasonDescription,
    double niftyPrice
  ) {}
}
