package org.tradebot.xts;

import io.vertx.core.json.JsonObject;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;
import org.tradebot.core.config.TradeConfig;

@ApplicationScoped
public class XtsSessionManager {

  private static final Logger LOG = Logger.getLogger(XtsSessionManager.class);
  private static final String SESSION_FILE = ".xts_session.json";

  @ConfigProperty(name = "XTS_ROOT_URL")
  String rootUrl;

  @ConfigProperty(name = "MARKET_API_KEY")
  String marketKey;

  @ConfigProperty(name = "MARKET_API_SECRET")
  String marketSecret;

  @ConfigProperty(name = "INTERACTIVE_API_KEY")
  String interactiveKey;

  @ConfigProperty(name = "INTERACTIVE_API_SECRET")
  String interactiveSecret;

  @ConfigProperty(name = "XTS_SOURCE", defaultValue = "WEBAPI")
  String source;

  @Inject
  TradeConfig tradeConfig;

  private XtsApi marketClient;
  private XtsApi interactiveClient;

  public synchronized XtsApi getMarketClient() {
    if (marketClient == null) {
      marketClient = new XtsApi(rootUrl, marketKey, marketSecret, source);
      ensureAuthenticated(marketClient, "market");
    }
    return marketClient;
  }

  public synchronized XtsApi getInteractiveClient() {
    if (interactiveClient == null) {
      interactiveClient = new XtsApi(rootUrl, interactiveKey, interactiveSecret, source);
      ensureAuthenticated(interactiveClient, "interactive");
    }
    return interactiveClient;
  }

  private void ensureAuthenticated(XtsApi client, String type) {
    JsonObject session = loadSession(type);
    if (session != null) {
      client.setSession(
        session.getString("token"),
        session.getString("userID"),
        session.getBoolean("isInvestorClient", false)
      );

      // Validate token
      try {
        JsonObject config = client.getConfig();
        if ("success".equals(config.getString("type"))) {
          LOG.infof("Reusing existing %s session from file.", type);
          return;
        } else {
          client.setSession(null, null, false);
          if (!tradeConfig.isBacktestMode()) {
            LOG.warnf("Cached %s token invalid (%s), logging in fresh...", type, config.getString("description"));
          }
        }
      } catch (Exception e) {
        LOG.warnf("Cached %s token invalid, logging in fresh...", type);
        client.setSession(null, null, false);
      }
    }

    LOG.infof("Logging into %s API...", type);
    try {
      JsonObject loginResult = "market".equals(type) ? client.marketDataLogin() : client.interactiveLogin();

      if ("success".equals(loginResult.getString("type"))) {
        saveSession(type, loginResult.getJsonObject("result"));
        LOG.infof("%s Login successful for user: %s", type, client.getUserId());
      } else {
        client.setSession(null, null, false); // Ensure token is cleared on failure
        String msg = "⚠️⚠️⚠️   " + type.toUpperCase() + " LOGIN FAILED: " + loginResult.getString("description");
        if (tradeConfig.isBacktestMode()) {
          LOG.warnf("%s (Ignored in backtest mode)", msg);
        } else {
          throw new XtsException(msg);
        }
      }
    } catch (Exception e) {
      if (tradeConfig.isBacktestMode()) {
        LOG.warnf("%s Login failed with error: %s (Ignored in backtest mode)", type, e.getMessage());
      } else {
        throw e;
      }
    }
  }

  private JsonObject loadSession(String type) {
    Path path = Paths.get(SESSION_FILE);
    if (!Files.exists(path)) {
      return null;
    }

    try {
      JsonObject allSessions = new JsonObject(Files.readString(path));
      if (allSessions.containsKey(type)) {
        JsonObject sess = allSessions.getJsonObject(type);
        Instant createdAt = Instant.parse(sess.getString("createdAt"));
        if (ChronoUnit.HOURS.between(createdAt, Instant.now()) < 23) {
          return sess;
        }
      }
    } catch (IOException e) {
      LOG.warn("Failed to load session file", e);
    }
    return null;
  }

  private void saveSession(String type, JsonObject result) {
    Path path = Paths.get(SESSION_FILE);
    JsonObject allSessions = new JsonObject();

    if (Files.exists(path)) {
      try {
        allSessions = new JsonObject(Files.readString(path));
      } catch (IOException e) {
        // Ignore
      }
    }

    JsonObject sess = new JsonObject()
      .put("token", result.getString("token"))
      .put("userID", result.getString("userID"))
      .put("isInvestorClient", result.getBoolean("isInvestorClient", false))
      .put("createdAt", Instant.now().toString());

    allSessions.put(type, sess);

    try {
      Files.writeString(path, allSessions.encodePrettily());
    } catch (IOException e) {
      LOG.error("Failed to save session file", e);
    }
  }
}
