package org.tradebot.models;

import java.time.LocalDate;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.tradebot.models.enums.InstrumentCategoryType;
import org.tradebot.models.enums.InstrumentKindType;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class Instrument {

  private long id;
  private String symbol;
  private InstrumentKindType type;
  private InstrumentCategoryType categoryType;
  private int lotSize;
  private Double strikePrice;
  private LocalDate expiryDate;
  private String description;
}
