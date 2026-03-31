package org.tradebot.core.logging;

import jakarta.enterprise.context.ApplicationScoped;
import org.jboss.logging.Logger;

/**
 * Lightweight helper for structured-style logging.
 * <p>
 * This is not a full structured logging implementation (such as Logstash Logback encoder,
 * JsonLayout, or similar). It provides a consistent key/value logging convention.
 */
@ApplicationScoped
public class StructuredLogger {

  private static final Logger LOG = Logger.getLogger(StructuredLogger.class);

  public void info(String message, Object... keyValues) {
    LOG.info(format(message, keyValues));
  }

  public void warn(String message, Object... keyValues) {
    LOG.warn(format(message, keyValues));
  }

  public void error(String message, Throwable t, Object... keyValues) {
    LOG.error(format(message, keyValues), t);
  }

  public void debug(String message, Object... keyValues) {
    if (LOG.isDebugEnabled()) {
      LOG.debug(format(message, keyValues));
    }
  }

  public void trace(String message, Object... keyValues) {
    if (LOG.isTraceEnabled()) {
      LOG.trace(format(message, keyValues));
    }
  }

  private String format(String message, Object... keyValues) {
    if (keyValues == null || keyValues.length == 0) {
      return message;
    }
    StringBuilder sb = new StringBuilder(message);
    sb.append(" | ");
    for (int i = 0; i < keyValues.length; i += 2) {
      String key = keyValues[i].toString();
      Object value = (i + 1) < keyValues.length ? keyValues[i + 1] : "<missing>";
      sb.append(key).append("=").append(value);
      if (i + 2 < keyValues.length) {
        sb.append(", ");
      }
    }
    return sb.toString();
  }
}
