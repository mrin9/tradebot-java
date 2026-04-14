package org.tradebot.xts;

import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import lombok.Getter;
import org.jboss.logging.Logger;

public class XtsApi {

  private static final Logger LOG = Logger.getLogger(XtsApi.class);

  @Getter
  private final String baseUrl;
  private final String apiKey;
  private final String secretKey;
  private final String source;
  private final HttpClient httpClient;
  @Getter
  private String token;
  @Getter
  private String userId;
  @Getter
  private boolean isInvestorClient;

  public XtsApi(String baseUrl, String apiKey, String secretKey, String source) {
    this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    this.apiKey = apiKey;
    this.secretKey = secretKey;
    this.source = source;
    this.httpClient = HttpClient.newBuilder()
      .connectTimeout(Duration.ofSeconds(10))
      .build();
  }

  public void setSession(String token, String userId, boolean isInvestorClient) {
    this.token = token;
    this.userId = userId;
    this.isInvestorClient = isInvestorClient;
  }

  public boolean isAuthenticated() {
    return token != null && !token.isBlank();
  }

  public JsonObject marketDataLogin() {
    return login("/apimarketdata/auth/login");
  }

  public JsonObject interactiveLogin() {
    return login("/interactive/auth/login");
  }

  private JsonObject login(String path) {
    try {
      JsonObject body = new JsonObject()
        .put("secretKey", secretKey)
        .put("appKey", apiKey)
        .put("source", source);

      HttpRequest request = HttpRequest.newBuilder()
        .uri(URI.create(baseUrl + path))
        .header("Content-Type", "application/json")
        .POST(HttpRequest.BodyPublishers.ofString(body.encode()))
        .build();

      HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
      JsonObject result = parseSafe(response);

      if (response.statusCode() == 200 && "success".equals(result.getString("type", ""))) {
        JsonObject data = result.getJsonObject("result");
        this.token = data.getString("token");
        this.userId = data.getString("userID");
        this.isInvestorClient = data.getBoolean("isInvestorClient", false);
      }
      return result;
    } catch (Exception e) {
      throw new XtsException("XTS Login Failed: " + e.getMessage());
    }
  }

  public String getMaster(String segment) {
    try {
      HttpRequest request = HttpRequest.newBuilder()
        .uri(URI.create(baseUrl + "/apimarketdata/instrument/master?exchangeSegmentList=" + segment))
        .header("authorization", token)
        .GET()
        .build();

      HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
      if (response.statusCode() != 200) {
        throw new XtsException("Failed to fetch master data: " + response.body());
      }
      return response.body();
    } catch (Exception e) {
      throw new XtsException("Error fetching master data: " + e.getMessage());
    }
  }

  public JsonObject getConfig() {
    try {
      HttpRequest request = HttpRequest.newBuilder()
        .uri(URI.create(baseUrl + "/apimarketdata/config/clientConfig"))
        .header("authorization", token)
        .GET()
        .build();

      HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
      return parseSafe(response);
    } catch (Exception e) {
      throw new XtsException("Error fetching config: " + e.getMessage());
    }
  }

  public JsonObject getOhlc(int exchangeSegment, long exchangeInstrumentId, String startTime, String endTime, int compressionValue) {
    try {
      String url = String.format("%s/apimarketdata/instruments/ohlc?exchangeSegment=%d&exchangeInstrumentID=%d&startTime=%s&endTime=%s&compressionValue=%d",
        baseUrl, exchangeSegment, exchangeInstrumentId, startTime.replace(" ", "%20"), endTime.replace(" ", "%20"), compressionValue);

      HttpRequest request = HttpRequest.newBuilder()
        .uri(URI.create(url))
        .header("authorization", token)
        .GET()
        .build();

      HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
      return parseSafe(response);
    } catch (Exception e) {
      throw new XtsException("Error fetching OHLC data: " + e.getMessage());
    }
  }

  public JsonObject subscribe(JsonArray instruments) {
    try {
      JsonObject body = new JsonObject()
        .put("instruments", instruments)
        .put("xtsMessageCode", 1501);

      HttpRequest request = HttpRequest.newBuilder()
        .uri(URI.create(baseUrl + "/apimarketdata/instruments/subscription"))
        .header("Content-Type", "application/json")
        .header("authorization", token)
        .POST(HttpRequest.BodyPublishers.ofString(body.encode()))
        .build();

      HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
      return parseSafe(response);
    } catch (Exception e) {
      LOG.error("XTS Subscription Failed", e);
      throw new XtsException("XTS Subscription Failed: " + e.getMessage());
    }
  }

  // --- Interactive API Methods ---

  public JsonObject placeOrder(String exchangeSegment, int exchangeInstrumentId, String orderSide,
    String orderType, int orderQuantity, double limitPrice, String orderUniqueIdentifier) {
    try {
      JsonObject body = new JsonObject()
        .put("exchangeSegment", exchangeSegment)
        .put("exchangeInstrumentId", exchangeInstrumentId)
        .put("productType", "NRML")
        .put("orderType", orderType)
        .put("orderSide", orderSide)
        .put("timeInForce", "DAY")
        .put("disclosedQuantity", 0)
        .put("orderQuantity", orderQuantity)
        .put("limitPrice", limitPrice)
        .put("stopPrice", 0)
        .put("orderUniqueIdentifier", orderUniqueIdentifier);

      HttpRequest request = HttpRequest.newBuilder()
        .uri(URI.create(baseUrl + "/interactive/orders"))
        .header("Content-Type", "application/json")
        .header("authorization", token)
        .POST(HttpRequest.BodyPublishers.ofString(body.encode()))
        .build();

      HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
      return parseSafe(response);
    } catch (Exception e) {
      LOG.error("XTS placeOrder Failed", e);
      throw new XtsException("XTS placeOrder Failed: " + e.getMessage());
    }
  }

  public JsonObject getOrderHistory(int appOrderId) {
    try {
      HttpRequest request = HttpRequest.newBuilder()
        .uri(URI.create(baseUrl + "/interactive/orders?appOrderID=" + appOrderId))
        .header("authorization", token)
        .GET()
        .build();

      HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
      return parseSafe(response);
    } catch (Exception e) {
      LOG.error("XTS getOrderHistory Failed", e);
      throw new XtsException("XTS getOrderHistory Failed: " + e.getMessage());
    }
  }

  public JsonObject cancelOrder(int appOrderId, String orderUniqueIdentifier) {
    try {
      JsonObject body = new JsonObject()
        .put("appOrderID", appOrderId)
        .put("orderUniqueIdentifier", orderUniqueIdentifier);

      HttpRequest request = HttpRequest.newBuilder()
        .uri(URI.create(baseUrl + "/interactive/orders"))
        .header("Content-Type", "application/json")
        .header("authorization", token)
        .method("DELETE", HttpRequest.BodyPublishers.ofString(body.encode()))
        .build();

      HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
      return parseSafe(response);
    } catch (Exception e) {
      LOG.error("XTS cancelOrder Failed", e);
      throw new XtsException("XTS cancelOrder Failed: " + e.getMessage());
    }
  }

  private JsonObject parseSafe(HttpResponse<String> response) {
    String body = response.body();
    if (body == null || !body.trim().startsWith("{")) {
      String cleanBody = (body != null) ? body.replaceAll("\\s+", " ").replaceAll("<[^>]*>", "").trim() : "";
      String snippet = cleanBody.length() > 40 ? cleanBody.substring(0, 40) + "..." : cleanBody;
      return new JsonObject()
        .put("type", "error")
        .put("description", "Non-JSON response (HTTP " + response.statusCode() + "): " + snippet);
    }
    return new JsonObject(body);
  }
}
