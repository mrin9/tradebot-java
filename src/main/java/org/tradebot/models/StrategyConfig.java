package org.tradebot.models;

import java.util.List;
import java.util.Map;

public record StrategyConfig(
  String strategyId,
  String name,
  int timeframeSeconds,
  List<IndicatorDef> indicators
) {
  public StrategyConfig {
    indicators = (indicators != null) ? List.copyOf(indicators) : List.of();
  }

  public record IndicatorDef(
    String type,
    String indicator,
    String instrumentType,
    Map<String, Object> params
  ) {
    public IndicatorDef {
      params = (params != null) ? Map.copyOf(params) : Map.of();
    }
  }
}
