package org.tradebot.models;

import java.util.List;
import java.util.Map;

public record StrategyConfig(
  String strategyId,
  String name,
  int timeframeSeconds,
  List<IndicatorDef> indicators
) {
  public record IndicatorDef(
    String type,
    String indicator,
    String instrumentType,
    Map<String, Object> params
  ) {
  }
}
