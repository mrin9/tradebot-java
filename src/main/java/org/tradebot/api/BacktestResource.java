package org.tradebot.api;

import io.smallrye.common.annotation.Blocking;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import java.util.List;
import org.tradebot.dto.BacktestDto;
import org.tradebot.repository.BacktestRepository;

@Path("/api/backtests")
@Produces(MediaType.APPLICATION_JSON)
@ApplicationScoped
@Blocking
public class BacktestResource {

    @Inject
    BacktestRepository repository;

    @GET
    public List<BacktestDto.Session> getBacktests() {
        return repository.findAll(50);
    }

    @GET
    @Path("/{sessionId}")
    public BacktestDto.Session getBacktest(@PathParam("sessionId") String sessionId) {
        BacktestDto.Session session = repository.findBySessionId(sessionId);
        if (session == null) {
            throw new jakarta.ws.rs.NotFoundException("Backtest session not found: " + sessionId);
        }
        return session;
    }
}
