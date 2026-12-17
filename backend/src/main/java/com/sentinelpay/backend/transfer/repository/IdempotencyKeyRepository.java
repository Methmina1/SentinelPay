package com.sentinelpay.backend.transfer.repository;

import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

@Repository
public class IdempotencyKeyRepository {

    private static final RowMapper<IdempotencyRecord> ROW_MAPPER = (rs, rowNum) ->
            new IdempotencyRecord(
                    rs.getObject("transfer_id", UUID.class),
                    rs.getString("request_hash"),
                    rs.getString("state"),
                    (Integer) rs.getObject("http_status"),
                    rs.getString("response_body")
            );

    private final NamedParameterJdbcTemplate jdbc;

    public IdempotencyKeyRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record IdempotencyRecord(
            UUID transferId,
            String requestHash,
            String state,
            Integer httpStatus,
            String responseBody
    ) {
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public int claim(
            UUID actorUserId,
            String operation,
            String idempotencyKey,
            String requestHash
    ) {
        return jdbc.update(
                """
                INSERT INTO idempotency_keys
                    (actor_user_id, operation, idempotency_key, request_hash)
                VALUES
                    (:actorUserId, :operation, :idempotencyKey, :requestHash)
                ON CONFLICT (actor_user_id, operation, idempotency_key)
                DO NOTHING
                """,
                new MapSqlParameterSource()
                        .addValue("actorUserId", actorUserId)
                        .addValue("operation", operation)
                        .addValue("idempotencyKey", idempotencyKey)
                        .addValue("requestHash", requestHash)
        );
    }

    public Optional<IdempotencyRecord> find(
            UUID actorUserId,
            String operation,
            String idempotencyKey
    ) {
        try {
            return Optional.ofNullable(jdbc.queryForObject(
                    """
                    SELECT transfer_id, request_hash, state, http_status, response_body
                    FROM idempotency_keys
                    WHERE actor_user_id = :actorUserId
                      AND operation = :operation
                      AND idempotency_key = :idempotencyKey
                    """,
                    new MapSqlParameterSource()
                            .addValue("actorUserId", actorUserId)
                            .addValue("operation", operation)
                            .addValue("idempotencyKey", idempotencyKey),
                    ROW_MAPPER
            ));
        } catch (EmptyResultDataAccessException ex) {
            return Optional.empty();
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void markCompleted(
            UUID actorUserId,
            String operation,
            String idempotencyKey,
            UUID transferId,
            int httpStatus,
            String responseBody
    ) {
        jdbc.update(
                """
                UPDATE idempotency_keys
                SET state = 'COMPLETED',
                    transfer_id = :transferId,
                    http_status = :httpStatus,
                    response_body = :responseBody
                WHERE actor_user_id = :actorUserId
                  AND operation = :operation
                  AND idempotency_key = :idempotencyKey
                """,
                new MapSqlParameterSource()
                        .addValue("actorUserId", actorUserId)
                        .addValue("transferId", transferId)
                        .addValue("httpStatus", httpStatus)
                        .addValue("responseBody", responseBody)
                        .addValue("operation", operation)
                        .addValue("idempotencyKey", idempotencyKey)
        );
    }
}
