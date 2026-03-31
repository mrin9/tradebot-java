package org.tradebot.integration;

import com.mongodb.client.MongoCollection;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.tradebot.core.config.MarketConstants;
import org.tradebot.models.Instrument;
import org.tradebot.models.enums.InstrumentCategoryType;
import org.tradebot.profiles.FrozenDbTestProfile;
import org.tradebot.repository.MongoConnectionManager;
import org.tradebot.services.ContractDiscoveryService;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@QuarkusTest
@TestProfile(FrozenDbTestProfile.class)
public class ContractDiscoveryServiceTest {

  @Inject
  ContractDiscoveryService service;

  @Inject
  MarketConstants constants;

  @Inject
  MongoConnectionManager connectionManager;

  private MongoCollection<Document> getMaster() {
    return connectionManager.getDatabase().getCollection(constants.getMasterCollection());
  }

  @BeforeEach
  public void setup() {
    getMaster().drop();

    // Seed some dummy contracts
    Document ce1 = new Document("exchangeInstrumentID", 1001L)
      .append("name", "NIFTY")
      .append("series", "OPTIDX")
      .append("strikePrice", 24000)
      .append("optionType", 3)
      .append("contractExpiration", "2026-03-20T00:00:00")
      .append("displayName", "NIFTY 24000 CE");

    Document pe1 = new Document("exchangeInstrumentID", 1002L)
      .append("name", "NIFTY")
      .append("series", "OPTIDX")
      .append("strikePrice", 24000)
      .append("optionType", 4)
      .append("contractExpiration", "2026-03-20T00:00:00")
      .append("displayName", "NIFTY 24000 PE");

    Document ce2 = new Document("exchangeInstrumentID", 1003L)
      .append("name", "NIFTY")
      .append("series", "OPTIDX")
      .append("strikePrice", 24000)
      .append("optionType", 3)
      .append("contractExpiration", "2026-03-27T00:00:00")// Next week
      .append("displayName", "NIFTY 24000 CE NEXT");

    getMaster().insertMany(List.of(ce1, pe1, ce2));
  }

  @Test
  public void testResolveOptionContract() {
    LocalDate today = LocalDate.of(2026, 3, 18);
    service.loadCache("NIFTY", "OPTIDX", today);

    Instrument ce = service.resolveOptionContract(24000.0, true, "NIFTY", "OPTIDX", today);
    assertThat(ce).isNotNull();
    assertThat(ce.getId()).isEqualTo(1001L);
    assertThat(ce.getCategoryType()).isEqualTo(InstrumentCategoryType.CE);

    Instrument pe = service.resolveOptionContract(24000.0, false, "NIFTY", "OPTIDX", today);
    assertThat(pe).isNotNull();
    assertThat(pe.getId()).isEqualTo(1002L);

    // Test nearest expiry resolution (20th should be picked over 27th)
    Instrument ceNearest = service.resolveOptionContract(24000.0, true, "NIFTY", "OPTIDX", today);
    assertThat(ceNearest.getId()).isEqualTo(1001L);

    // Test caching mechanism
    service.loadCache("NIFTY", "OPTIDX", today);
    Instrument cachedCe = service.resolveOptionContract(24000.0, true, "NIFTY", "OPTIDX", today);
    assertThat(cachedCe.getId()).isEqualTo(1001L);
  }

  @Test
  public void testGetAtmStrike() {
    assertThat(service.getAtmStrike(24024.5, 50)).isEqualTo(24000.0);
    assertThat(service.getAtmStrike(24025.0, 50)).isEqualTo(24050.0);
    assertThat(service.getAtmStrike(24049.9, 50)).isEqualTo(24050.0);
  }

  @Test
  public void testResolveOptionContractWithFallback() {
    LocalDate today = LocalDate.of(2026, 3, 18);
    service.loadCache("NIFTY", "OPTIDX", today);

    // 1. Exact match (ATM 24000)
    Instrument ce = service.resolveOptionContractWithFallback(24000.0, true, "NIFTY", "OPTIDX", today, 24000.0);
    assertThat(ce.getId()).isEqualTo(1001L);

    // 2. Far OTM match (OTM-50 = 26500) -> Should return highest (24000 is highest in dummy data)
    Instrument farOtm = service.resolveOptionContractWithFallback(26500.0, true, "NIFTY", "OPTIDX", today, 24000.0);
    assertThat(farOtm.getId()).isEqualTo(1001L); 

    // 3. Far ITM match (ITM-50 = 21500) -> Should return lowest (24000 is lowest in dummy data)
    Instrument farItm = service.resolveOptionContractWithFallback(21500.0, true, "NIFTY", "OPTIDX", today, 24000.0);
    assertThat(farItm.getId()).isEqualTo(1001L);
  }
}
