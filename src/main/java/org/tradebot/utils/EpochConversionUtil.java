package org.tradebot.utils;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import org.eclipse.microprofile.config.ConfigProvider;

public class EpochConversionUtil {

  // 10 years (1970 to 1980) including leap years 1972, 1976
  // 3652 days * 86400 seconds = 315532800
  public static final long XTS_EPOCH_OFFSET = 315532800L;

  // IST offset from UTC in seconds (5 hours 30 minutes) - Loaded from config
  public static final long IST_OFFSET_SECONDS = ConfigProvider.getConfig().getValue("XTS_TIME_OFFSET", Long.class);

  public static final ZoneId MARKET_TZ = ZoneId.of(ConfigProvider.getConfig().getOptionalValue("tradebot.market.timezone", String.class).orElse("Asia/Kolkata"));

  /**
   * Converts an XTS Socket timestamp (seconds since 1980-01-01 00:00:00 IST)
   * to a standard Java Instant (UTC).
   */
  public static Instant socketTimestampToInstant(long xtsSocketSeconds) {
    if (xtsSocketSeconds < 0) {
      return null;
    }

    long utcSeconds = xtsSocketSeconds + XTS_EPOCH_OFFSET - IST_OFFSET_SECONDS;
    return Instant.ofEpochSecond(utcSeconds);
  }

  /**
   * Converts an XTS REST API timestamp (seconds since 1970-01-01 00:00:00 IST)
   * to a standard Java Instant (UTC).
   */
  public static Instant restTimestampToInstant(long xtsRestSeconds) {
    if (xtsRestSeconds < 0) {
      return null;
    }

    long utcSeconds = xtsRestSeconds - IST_OFFSET_SECONDS;
    return Instant.ofEpochSecond(utcSeconds);
  }

  /**
   * Returns the ZonedDateTime in IST for logging/display.
   */
  public static ZonedDateTime toMarketTime(Instant instant) {
    if (instant == null) {
      return null;
    }
    return instant.atZone(MARKET_TZ);
  }

  private EpochConversionUtil() {
  }
}
