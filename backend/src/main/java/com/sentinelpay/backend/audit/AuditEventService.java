package com.sentinelpay.backend.audit;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.UUID;

@Service
public class AuditEventService {

    private final NamedParameterJdbcTemplate jdbc;

    public AuditEventService(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @org.springframework.transaction.annotation.Transactional(propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public void recordAuthEvent(UUID actorUserId, String eventType, UUID correlationId, String details) {
        jdbc.update(
                """
                INSERT INTO audit_events (actor_user_id, event_type, correlation_id, details)
                VALUES (:actorUserId, :eventType, :correlationId, :details)
                """,
                new MapSqlParameterSource()
                        .addValue("actorUserId", actorUserId)
                        .addValue("eventType", eventType)
                        .addValue("correlationId", correlationId)
                        .addValue("details", details)
        );
    }
}

