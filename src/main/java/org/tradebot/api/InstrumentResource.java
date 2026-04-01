package org.tradebot.api;

import static com.mongodb.client.model.Projections.excludeId;

import io.smallrye.common.annotation.Blocking;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import java.util.Collections;
import java.util.List;
import org.bson.Document;
import org.tradebot.repository.MasterDataRepository;

import java.util.stream.Collectors;
import org.tradebot.dto.InstrumentDto;

@Path("/api/instruments")
@Produces(MediaType.APPLICATION_JSON)
@ApplicationScoped
@Blocking
public class InstrumentResource {

    @Inject
    MasterDataRepository masterDataRepository;

    @GET
    public List<InstrumentDto> getInstruments() {
        // We use a custom query since we need fields like activeDates that aren't in the basic Instrument model
        List<Document> docs = masterDataRepository.findAllDocuments(excludeId());

        return docs.stream().map(doc -> {
            List<String> dates = doc.getList("activeDates", String.class);
            String refDate = null;
            if (dates != null && !dates.isEmpty()) {
                List<String> sortedDates = new java.util.ArrayList<>(dates);
                Collections.sort(sortedDates, Collections.reverseOrder());
                refDate = sortedDates.get(0);
            }

            return new InstrumentDto(
                doc.get("exchangeInstrumentID") instanceof Number n ? n.longValue() : 0L,
                doc.get("displayName") != null ? String.valueOf(doc.get("displayName")) : null,
                doc.get("description") != null ? String.valueOf(doc.get("description")) : null,
                doc.get("instrumentType") != null ? String.valueOf(doc.get("instrumentType")) : null,
                dates,
                refDate
            );
        })
        .sorted((a, b) -> {
            int res = (b.referenceDate() != null ? b.referenceDate() : "")
                        .compareTo(a.referenceDate() != null ? a.referenceDate() : "");
            if (res == 0) {
                res = (b.instrumentType() != null ? b.instrumentType() : "")
                        .compareTo(a.instrumentType() != null ? a.instrumentType() : "");
            }
            return res;
        })
        .collect(Collectors.toList());
    }
}
