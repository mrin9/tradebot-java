package org.tradebot.profiles;

import io.quarkus.test.junit.QuarkusTestProfile;

import java.util.HashMap;
import java.util.Map;

public class FrozenDbTestProfile implements QuarkusTestProfile {
  @Override
  public Map<String, String> getConfigOverrides() {
    Map<String, String> overrides = new HashMap<>();
    overrides.put("quarkus.mongodb.database", "tradebot_frozen");
    overrides.put("tradebot.db.name", "tradebot_frozen");

    // Collection overrides matching MarketConstants
    overrides.put("tradebot.collection.nifty.candles", "nifty_candles_frozen");
    overrides.put("tradebot.collection.options.candles", "options_candles_frozen");
    overrides.put("tradebot.collection.master", "instruments_frozen");
    overrides.put("tradebot.collection.strategy-indicator", "strategy_indicators_frozen");

    return overrides;
  }

  @Override
  public String getConfigProfile() {
    return "frozen";
  }
}
