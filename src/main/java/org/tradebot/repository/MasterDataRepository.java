package org.tradebot.repository;

import static com.mongodb.client.model.Filters.and;
import static com.mongodb.client.model.Filters.eq;
import static com.mongodb.client.model.Filters.gte;
import static com.mongodb.client.model.Projections.excludeId;
import static com.mongodb.client.model.Projections.fields;
import static com.mongodb.client.model.Projections.include;
import static com.mongodb.client.model.Sorts.ascending;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.UpdateOneModel;
import com.mongodb.client.model.UpdateOptions;
import com.mongodb.client.model.WriteModel;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.tradebot.core.config.MarketConstants;
import org.tradebot.models.Instrument;
import org.tradebot.models.enums.InstrumentCategoryType;
import org.tradebot.models.enums.InstrumentKindType;

@ApplicationScoped
public class MasterDataRepository {

  @Inject
  MongoConnectionManager connectionManager;

  @Inject
  MarketConstants constants;

  private MongoCollection<Document> getCollection() {
    return connectionManager.getDatabase().getCollection(constants.getMasterCollection());
  }

  public void markAllAsOld() {
    getCollection().updateMany(new Document(), new Document("$set", new Document("isOld", true)));
  }

  public void bulkUpsert(List<Map<String, Object>> instruments) {
    if (instruments.isEmpty()) {
      return;
    }

    List<WriteModel<Document>> ops = new ArrayList<>();
    for (Map<String, Object> inst : instruments) {
      Document doc = new Document(inst);
      doc.put("isOld", false);

      Document filter = new Document("exchangeInstrumentID", inst.get("exchangeInstrumentID"));
      ops.add(new UpdateOneModel<>(filter, new Document("$set", doc), new UpdateOptions().upsert(true)));
    }

    getCollection().bulkWrite(ops);
  }

  public long cleanup(List<String> allowedSeries, long niftyInstrumentId) {
    Document filter = new Document()
      .append("series", new Document("$nin", allowedSeries))
      .append("exchangeInstrumentID", new Document("$ne", niftyInstrumentId));

    return getCollection().deleteMany(filter).getDeletedCount();
  }

  public Document findByInstrumentId(long instrumentId) {
    return getCollection().find(new Document("exchangeInstrumentID", instrumentId)).first();
  }

  public Instrument findById(long instrumentId) {
    Document doc = findByInstrumentId(instrumentId);
    return doc != null ? mapToInstrument(doc) : null;
  }

  public Instrument findByDescription(String description) {
    Document doc = getCollection().find(new Document("description", description)).first();
    return doc != null ? mapToInstrument(doc) : null;
  }

  public Instrument findBySymbol(String symbol) {
    Document doc = getCollection().find(new Document("displayName", symbol)).first();
    if (doc == null) {
      doc = getCollection().find(new Document("name", symbol)).first();
    }
    return doc != null ? mapToInstrument(doc) : null;
  }

  public List<Instrument> findAll() {
    List<Instrument> instruments = new ArrayList<>();
    getCollection().find().forEach(doc -> instruments.add(mapToInstrument(doc)));
    return instruments;
  }

  public List<Instrument> findAll(Bson projection) {
    List<Instrument> instruments = new ArrayList<>();
    var find = getCollection().find();
    if (projection != null) {
      find.projection(projection);
    }
    find.forEach(doc -> instruments.add(mapToInstrument(doc)));
    return instruments;
  }

  public List<Document> findAllDocuments() {
    return findAllDocuments(null);
  }

  public List<Document> findAllDocuments(Bson projection) {
    List<Document> docs = new ArrayList<>();
    var find = getCollection().find();
    if (projection != null) {
      find.projection(projection);
    }
    find.forEach(docs::add);
    return docs;
  }

  private Instrument mapToInstrument(Document doc) {
    Instrument inst = new Instrument();
    Object id = doc.get("exchangeInstrumentID");
    inst.setId(id instanceof Number ? ((Number) id).longValue() : 0L);
    inst.setSymbol(doc.getString("displayName"));
    inst.setDescription(doc.getString("description"));
    return inst;
  }

  /**
   * Find all contracts (options and spot) for a symbol and series expiring on or
   * after effectiveDate.
   */
  public List<Instrument> findContractsBySymbolAndSeries(String symbol, String series, LocalDate effectiveDate) {
    String isoDate = effectiveDate.format(DateTimeFormatter.ISO_LOCAL_DATE);

    Bson query = and(
      eq("name", symbol),
      eq("series", series),
      gte("contractExpiration", isoDate));

    Bson projection = fields(
      include("exchangeInstrumentID", "strikePrice", "optionType", "description", "displayName",
        "contractExpiration"),
      excludeId());

    List<Instrument> instruments = new ArrayList<>();

    try {
      for (Document doc : getCollection().find(query).projection(projection)) {
        Instrument inst = mapDocumentToInstrument(doc);
        instruments.add(inst);
      }
    } catch (Exception e) {
      // Log error if needed, return empty list
    }

    return instruments;
  }

  /**
   * Find a specific contract by strike price and option type (CE/PE).
   * Returns the contract with the nearest expiration date.
   */
  public Instrument findContractByStrikeAndType(String symbol, String series, double strikePrice, int optionType,
                                                 LocalDate currentDate) {
    String isoDate = currentDate.format(DateTimeFormatter.ISO_LOCAL_DATE);

    Bson query = and(
      eq("name", symbol),
      eq("series", series),
      eq("strikePrice", strikePrice),
      eq("optionType", optionType),
      gte("contractExpiration", isoDate));

    Bson projection = fields(
      include("exchangeInstrumentID", "strikePrice", "optionType", "description", "displayName",
        "contractExpiration"),
      excludeId());

    Document doc = getCollection().find(query)
      .projection(projection)
      .sort(ascending("contractExpiration"))
      .first();

    if (doc != null) {
      return mapDocumentToInstrument(doc);
    }

    return null;
  }

  /**
   * Map MongoDB Document to a fully populated Instrument model with option
   * details.
   */
  private Instrument mapDocumentToInstrument(Document doc) {
    Instrument inst = new Instrument();

    // Exchange ID
    Object idObj = doc.get("exchangeInstrumentID");
    inst.setId(idObj instanceof Number ? ((Number) idObj).longValue() : 0L);
    inst.setSymbol(doc.getString("displayName"));

    // Strike price (if present)
    Object strikeObj = doc.get("strikePrice");
    Double strike = null;
    if (strikeObj instanceof Number) {
      strike = ((Number) strikeObj).doubleValue();
    }
    inst.setStrikePrice(strike);

    // Option type mapping
    int optType = doc.getInteger("optionType", 0);
    if (optType == 3) {
      inst.setCategoryType(InstrumentCategoryType.CE);
      inst.setType(InstrumentKindType.OPTIONS);
    } else if (optType == 4) {
      inst.setCategoryType(InstrumentCategoryType.PE);
      inst.setType(InstrumentKindType.OPTIONS);
    } else if (optType == 1) {
      inst.setCategoryType(InstrumentCategoryType.SPOT);
      inst.setType(InstrumentKindType.CASH);
    }

    // Expiry date
    String expStr = doc.getString("contractExpiration");
    if (expStr != null && expStr.length() >= 10) {
      inst.setExpiryDate(LocalDate.parse(expStr.substring(0, 10), DateTimeFormatter.ISO_LOCAL_DATE));
    }

    return inst;
  }
}
