package com.sentinelpay.backend.risk.repository;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * Read-only, parameterised historical feature queries. All values are bound
 * parameters; no user-controlled value is concatenated into SQL.
 *
 * <p>Historical activity means COMPLETED or REVERSED WALLET_TRANSFER records
 * created strictly before the evaluation reference time. REQUESTED, pending,
 * REJECTED and BLOCKED transfers never contribute.</p>
 */
@Repository
public class RiskFeatureRepository {

    /** Internal, non-user-controlled SQL fragment; safe to inline. */
    private static final String QUALIFYING =
            "transfer_kind = 'WALLET_TRANSFER' AND status IN ('COMPLETED', 'REVERSED')";

    private final NamedParameterJdbcTemplate jdbc;

    public RiskFeatureRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record HistoryStats(long count, BigDecimal averageAmountMinor) {
    }

    public record WindowStats(long count, long totalAmountMinor) {
    }

    public HistoryStats historicalOutgoing(
            UUID senderAccountId,
            Instant referenceTime,
            Duration lookback,
            UUID currentTransferId
    ) {
        String sql = "SELECT count(*) AS transfer_count, "
                + "COALESCE(avg(amount_minor), 0) AS average_amount "
                + "FROM transfers "
                + "WHERE sender_account_id = :senderAccountId "
                + "AND " + QUALIFYING + " "
                + "AND created_at >= :fromTime "
                + "AND created_at < :referenceTime "
                + "AND id <> :currentTransferId";
        return jdbc.queryForObject(
                sql,
                parameters(senderAccountId, referenceTime.minus(lookback), referenceTime, currentTransferId),
                (rs, rowNum) -> new HistoryStats(
                        rs.getLong("transfer_count"),
                        rs.getBigDecimal("average_amount")
                )
        );
    }

    public WindowStats outgoingInWindow(
            UUID senderAccountId,
            Instant fromTime,
            Instant referenceTime,
            UUID currentTransferId
    ) {
        return windowStats(
                "sender_account_id = :senderAccountId", senderAccountId,
                fromTime, referenceTime, currentTransferId
        );
    }

    public long recipientInboundInWindow(
            UUID recipientAccountId,
            Instant fromTime,
            Instant referenceTime,
            UUID currentTransferId
    ) {
        return windowStats(
                "recipient_account_id = :recipientAccountId", recipientAccountId,
                fromTime, referenceTime, currentTransferId
        ).count();
    }

    public boolean previousTransferToRecipient(
            UUID senderAccountId,
            UUID recipientAccountId,
            Instant referenceTime,
            UUID currentTransferId
    ) {
        String sql = "SELECT EXISTS ( "
                + "SELECT 1 FROM transfers "
                + "WHERE sender_account_id = :senderAccountId "
                + "AND recipient_account_id = :recipientAccountId "
                + "AND " + QUALIFYING + " "
                + "AND created_at < :referenceTime "
                + "AND id <> :currentTransferId "
                + ")";
        Boolean exists = jdbc.queryForObject(
                sql,
                parameters(senderAccountId, referenceTime.minus(Duration.ofDays(3650)), referenceTime, currentTransferId)
                        .addValue("recipientAccountId", recipientAccountId),
                Boolean.class
        );
        return Boolean.TRUE.equals(exists);
    }

    public long nearThresholdOutgoingCount(
            UUID senderAccountId,
            Instant fromTime,
            Instant referenceTime,
            long lowerBoundMinor,
            long upperBoundMinor,
            UUID currentTransferId
    ) {
        String sql = "SELECT count(*) FROM transfers "
                + "WHERE sender_account_id = :senderAccountId "
                + "AND " + QUALIFYING + " "
                + "AND amount_minor >= :lowerBoundMinor "
                + "AND amount_minor < :upperBoundMinor "
                + "AND created_at >= :fromTime "
                + "AND created_at < :referenceTime "
                + "AND id <> :currentTransferId";
        Long count = jdbc.queryForObject(
                sql,
                parameters(senderAccountId, fromTime, referenceTime, currentTransferId)
                        .addValue("lowerBoundMinor", lowerBoundMinor)
                        .addValue("upperBoundMinor", upperBoundMinor),
                Long.class
        );
        return count == null ? 0L : count;
    }

    private WindowStats windowStats(
            String accountPredicate,
            UUID accountId,
            Instant fromTime,
            Instant referenceTime,
            UUID currentTransferId
    ) {
        String sql = "SELECT count(*) AS transfer_count, "
                + "COALESCE(sum(amount_minor), 0) AS total_amount "
                + "FROM transfers "
                + "WHERE " + accountPredicate + " "
                + "AND " + QUALIFYING + " "
                + "AND created_at >= :fromTime "
                + "AND created_at < :referenceTime "
                + "AND id <> :currentTransferId";
        return jdbc.queryForObject(
                sql,
                parameters(accountId, fromTime, referenceTime, currentTransferId),
                (rs, rowNum) -> new WindowStats(
                        rs.getLong("transfer_count"),
                        rs.getLong("total_amount")
                )
        );
    }

    private MapSqlParameterSource parameters(
            UUID accountId,
            Instant fromTime,
            Instant referenceTime,
            UUID currentTransferId
    ) {
        return new MapSqlParameterSource()
                .addValue("senderAccountId", accountId)
                .addValue("recipientAccountId", accountId)
                .addValue("fromTime", Timestamp.from(fromTime))
                .addValue("referenceTime", Timestamp.from(referenceTime))
                .addValue("currentTransferId", currentTransferId);
    }
}
