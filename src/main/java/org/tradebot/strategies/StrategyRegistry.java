package org.tradebot.strategies;

import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import java.util.HashMap;
import java.util.Map;
import org.jboss.logging.Logger;

@ApplicationScoped
public class StrategyRegistry {
  private static final Logger LOG = Logger.getLogger(StrategyRegistry.class);
  private final Map<String, TradingStrategy> registry = new HashMap<>();
  @Inject
  Instance<TradingStrategy> strategies;

  void onStart(@Observes StartupEvent ev) {
    for (TradingStrategy strategy : strategies) {
      // Get the real class name even if it's a proxy
      String className = strategy.getClass().getSimpleName();
      if (className.contains("_ClientProxy")) {
        className = strategy.getClass().getSuperclass().getSimpleName();
      }

      String id = className.replace("Strategy", "").toLowerCase();
      // Handle camelCase to kebab-case conversion if needed,
      // but for now simple lowercase is fine for 'tripleconfirmation'
      registry.put(id, strategy);
      LOG.infof("Registered Strategy: %s as ID: %s", className, id);
    }
  }

  public TradingStrategy get(String strategyId) {
    if (strategyId == null) {
      return null;
    }
    String normalized = strategyId.replace("-", "").toLowerCase();
    return registry.get(normalized);
  }
}
