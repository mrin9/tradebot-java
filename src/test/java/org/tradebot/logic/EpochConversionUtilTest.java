package org.tradebot.logic;

import io.quarkus.test.junit.QuarkusTest;
import org.junit.jupiter.api.Test;
import org.tradebot.utils.EpochConversionUtil;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;

import static org.assertj.core.api.Assertions.assertThat;

@QuarkusTest
public class EpochConversionUtilTest {

  @Test
  public void testXtsEpochToInstant() {
    // XTS Socket Epoch starts from 1980-01-01 00:00:00 IST
    // Logic: xtsSeconds + 315532800 - 19800 = 315513000 (UTC)

    long xtsSeconds = 0;
    Instant instant = EpochConversionUtil.socketTimestampToInstant(xtsSeconds);
    assertThat(instant.getEpochSecond()).isEqualTo(315513000L);

    ZonedDateTime ist = instant.atZone(ZoneId.of("Asia/Kolkata"));
    assertThat(ist.getYear()).isEqualTo(1980);
    assertThat(ist.getMonthValue()).isEqualTo(1);
    assertThat(ist.getDayOfMonth()).isEqualTo(1);
    assertThat(ist.getHour()).isEqualTo(0);
  }

  @Test
  public void testRecentTimestampConversion() {
    // A recent timestamp: 2026-03-18 07:00:00 IST
    ZonedDateTime ist = ZonedDateTime.of(2026, 3, 18, 7, 0, 0, 0, ZoneId.of("Asia/Kolkata"));
    long unixTs = ist.toInstant().getEpochSecond();

    // xts_seconds = unix_seconds - 315532800 + 19800
    // = 1773919800 - 315532800 + 19800 = 1458406800
    long xtsSeconds = unixTs - EpochConversionUtil.XTS_EPOCH_OFFSET + 19800L;

    Instant converted = EpochConversionUtil.socketTimestampToInstant(xtsSeconds);
    assertThat(converted.getEpochSecond()).isEqualTo(unixTs);
  }
}
