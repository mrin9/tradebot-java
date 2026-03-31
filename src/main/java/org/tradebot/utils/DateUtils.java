package org.tradebot.utils;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import org.eclipse.microprofile.config.ConfigProvider;

public final class DateUtils {

  public static final ZoneId MARKET_TZ = ZoneId.of(ConfigProvider.getConfig().getOptionalValue("tradebot.market.timezone", String.class).orElse("Asia/Kolkata"));
  public static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd");

  private DateUtils() {
  }

  public static ZonedDateTime instantToIst(Instant instant) {
    if (instant == null) {
      return null;
    }
    return instant.atZone(MARKET_TZ);
  }

}
