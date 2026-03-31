package org.tradebot.repository;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoDatabase;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;

/**
 * Manages access to the underlying MongoDB database using the standard Java driver.
 */
@ApplicationScoped
public class MongoConnectionManager {

  @Inject
  MongoClient mongoClient;

  @ConfigProperty(name = "tradebot.db.name", defaultValue = "tradebot")
  String databaseName;

  public MongoDatabase getDatabase() {
    return mongoClient.getDatabase(databaseName);
  }
}
