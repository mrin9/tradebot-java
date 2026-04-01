package org.tradebot.core;

import io.quarkus.runtime.Quarkus;
import io.quarkus.runtime.annotations.QuarkusMain;

/**
 * Custom entry point for the Tradebot application.
 * Decouples the CLI and API by dynamically disabling the HTTP server if subcommands are used.
 */
@QuarkusMain
public class Entrypoint {

    public static void main(String... args) {
        if (args.length > 0) {
            // Use port 0 for CLI subcommands to avoid port conflicts with a running API server (port 8080)
            // This allows the CLI to start its own "silent" server on a random port.
            System.setProperty("quarkus.http.port", "0");
        }
        
        // Start the Quarkus application
        Quarkus.run(args);
    }
}
