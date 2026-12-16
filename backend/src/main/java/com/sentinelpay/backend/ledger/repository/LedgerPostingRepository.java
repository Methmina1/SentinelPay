package com.sentinelpay.backend.ledger.repository;

import com.sentinelpay.backend.ledger.entity.LedgerEntry;
import com.sentinelpay.backend.ledger.entity.LedgerTransaction;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Types;
import java.time.OffsetDateTime;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Repository
public class LedgerPostingRepository {

    private final NamedParameterJdbcTemplate jdbc;

    public LedgerPostingRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record LedgerEntryRow(
            UUID id,
            UUID ledgerTransactionId,
            UUID accountId,
            long amountDeltaMinor,
            Instant createdAt
    ) {}

    private static final RowMapper<LedgerEntryRow> ENTRY_MAPPER =
            (rs, rowNum) -> new LedgerEntryRow(
                    rs.getObject("id", UUID.class),
                    rs.getObject("ledger_transaction_id", UUID.class),
                    rs.getObject("account_id", UUID.class),
                    rs.getLong("amount_delta_minor"),
                    rs.getObject("created_at", OffsetDateTime.class).toInstant()
            );

    @Transactional(propagation = Propagation.MANDATORY)
    public UUID insertLedgerTransaction(LedgerTransaction transaction) {
        Objects.requireNonNull(transaction, "Ledger transaction cannot be null");

        String sql = """
                INSERT INTO ledger_transactions (
                    transfer_id,
                    posting_type,
                    reverses_ledger_transaction_id
                )
                VALUES (
                    :transferId,
                    :postingType,
                    :reversesId
                )
                RETURNING id
                """;

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("transferId", transaction.getTransferId())
                .addValue("postingType", transaction.getPostingType().name())
                .addValue("reversesId", transaction.getReversesLedgerTransactionId(), Types.OTHER);

        return Objects.requireNonNull(jdbc.queryForObject(sql, params, UUID.class));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public UUID insertLedgerEntry(LedgerEntry entry) {
        Objects.requireNonNull(entry, "Ledger entry cannot be null");

        String sql = """
                INSERT INTO ledger_entries (
                    ledger_transaction_id,
                    account_id,
                    amount_delta_minor
                )
                VALUES (
                    :ledgerTransactionId,
                    :accountId,
                    :amountDeltaMinor
                )
                RETURNING id
                """;

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("ledgerTransactionId", entry.getLedgerTransactionId())
                .addValue("accountId", entry.getAccountId())
                .addValue("amountDeltaMinor", entry.getAmountDeltaMinor());

        return Objects.requireNonNull(jdbc.queryForObject(sql, params, UUID.class));
    }

    /*
     * Retrieve all ledger entries associated with a transfer.
     * Includes original and reversal postings.
     */
    @Transactional(readOnly = true)
    public List<LedgerEntryRow> findEntriesByTransferId(UUID transferId) {
        String sql = """
                SELECT
                    e.id,
                    e.ledger_transaction_id,
                    e.account_id,
                    e.amount_delta_minor,
                    e.created_at
                FROM ledger_entries e
                JOIN ledger_transactions lt
                    ON lt.id = e.ledger_transaction_id
                WHERE lt.transfer_id = :transferId
                ORDER BY
                    lt.created_at ASC,
                    e.created_at ASC,
                    e.id ASC
                """;

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("transferId", transferId);

        return jdbc.query(sql, params, ENTRY_MAPPER);
    }

    /*
     * Retrieve an account's ledger history. Supports pagination.
     */
    @Transactional(readOnly = true)
    public List<LedgerEntryRow> findEntriesByAccountId(UUID accountId, int limit, int offset) {
        if (limit < 1 || limit > 100 || offset < 0) {
            throw new IllegalArgumentException("Invalid pagination parameters");
        }

        String sql = """
                SELECT
                    id,
                    ledger_transaction_id,
                    account_id,
                    amount_delta_minor,
                    created_at
                FROM ledger_entries
                WHERE account_id = :accountId
                ORDER BY created_at DESC, id DESC
                LIMIT :limit
                OFFSET :offset
                """;

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("accountId", accountId)
                .addValue("limit", limit)
                .addValue("offset", offset);

        return jdbc.query(sql, params, ENTRY_MAPPER);
    }

    /*
     * Find the original ledger transaction associated with a transfer.
     * Used when creating a reversal.
     */
    @Transactional(readOnly = true)
    public Optional<UUID> findOriginalPostingIdByTransferId(UUID transferId) {
        String sql = """
                SELECT id
                FROM ledger_transactions
                WHERE transfer_id = :transferId
                  AND posting_type = 'ORIGINAL'
                """;

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("transferId", transferId);

        List<UUID> results = jdbc.query(sql, params, (rs, rowNum) -> rs.getObject("id", UUID.class));
        return results.stream().findFirst();
    }
}
