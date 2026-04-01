package org.tradebot.repository;

import static org.bson.codecs.configuration.CodecRegistries.fromProviders;
import static org.bson.codecs.configuration.CodecRegistries.fromRegistries;

import com.mongodb.MongoClientSettings;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoDatabase;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.bson.codecs.configuration.CodecRegistry;
import org.bson.codecs.pojo.PojoCodecProvider;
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
    CodecRegistry pojoCodecRegistry = fromRegistries(
            MongoClientSettings.getDefaultCodecRegistry(),
            fromProviders(PojoCodecProvider.builder().automatic(true).build())
    );
    
    return mongoClient.getDatabase(databaseName).withCodecRegistry(pojoCodecRegistry);
  }
}
