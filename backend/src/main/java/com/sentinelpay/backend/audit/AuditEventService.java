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

    /**
     * Records a financial decision event inside the caller's transaction so the
     * audit row commits or rolls back together with the transfer to which it
     * refers. {@code case_id} is deliberately left NULL: the schema forbids a
     * row carrying both a case and a transfer reference.
     */
    @org.springframework.transaction.annotation.Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void recordTransferEvent(
            UUID actorUserId,
            UUID transferId,
            String eventType,
            UUID correlationId,
            String details
    ) {
        jdbc.update(
                """
                INSERT INTO audit_events (actor_user_id, transfer_id, event_type, correlation_id, details)
                VALUES (:actorUserId, :transferId, :eventType, :correlationId, :details)
                """,
                new MapSqlParameterSource()
                        .addValue("actorUserId", actorUserId)
                        .addValue("transferId", transferId)
                        .addValue("eventType", eventType)
                        .addValue("correlationId", correlationId)
                        .addValue("details", details)
        );
    }

    /**
     * Records a case-scoped event in the caller's transaction. {@code transfer_id}
     * is deliberately left NULL because ck_audit_subject_xor forbids carrying both
     * a case and its implied transfer reference; the transfer ID belongs in details.
     */
    @org.springframework.transaction.annotation.Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void recordCaseEvent(
            UUID actorUserId,
            UUID caseId,
            String eventType,
            UUID correlationId,
            String details
    ) {
        jdbc.update(
                """
                INSERT INTO audit_events (actor_user_id, case_id, event_type, correlation_id, details)
                VALUES (:actorUserId, :caseId, :eventType, :correlationId, :details)
                """,
                new MapSqlParameterSource()
                        .addValue("actorUserId", actorUserId)
                        .addValue("caseId", caseId)
                        .addValue("eventType", eventType)
                        .addValue("correlationId", correlationId)
                        .addValue("details", details)
        );
    }
}

