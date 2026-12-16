
package com.sentinelpay.backend.ledger.repository;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Repository
public class LedgerReconciliationRepository {

    private final NamedParameterJdbcTemplate jdbc;

    public LedgerReconciliationRepository(
            NamedParameterJdbcTemplate jdbc
    ) {
        this.jdbc = jdbc;
    }

    /*
     * Represents one reconciliation problem.
     */
    public record ReconciliationIssue(
            String code,
            UUID referenceId,
            String details
    ) {}

    private static final RowMapper<ReconciliationIssue> ISSUE_MAPPER =
            (rs, rowNum) -> new ReconciliationIssue(
                    rs.getString("issue_code"),
                    rs.getObject("reference_id", UUID.class),
                    rs.getString("details")
            );


    /*
     * 1. Count ledger transactions.
     */
    @Transactional(readOnly = true)
    public long countLedgerTransactions() {

        String sql = """
                SELECT COUNT(*)
                FROM ledger_transactions
                """;

        Long result = jdbc.queryForObject(
                sql,
                new MapSqlParameterSource(),
                Long.class
        );

        return result == null ? 0L : result;
    }


    /*
     * 2. Count ledger entries.
     */
    @Transactional(readOnly = true)
    public long countLedgerEntries() {

        String sql = """
                SELECT COUNT(*)
                FROM ledger_entries
                """;

        Long result = jdbc.queryForObject(
                sql,
                new MapSqlParameterSource(),
                Long.class
        );

        return result == null ? 0L : result;
    }


    /*
     * 3. Find invalid ledger posting groups.
     *
     * Checks:
     * - Exactly two entries.
     * - Total amount equals zero.
     * - Original debit/credit matches the transfer.
     * - Reversal correctly inverts the original.
     * - Reversal references the correct original posting.
     */
    @Transactional(readOnly = true)
    public List<ReconciliationIssue> findInvalidLedgerGroups() {

        String sql = """
                WITH grouped AS (
                    SELECT
                        lt.id,
                        lt.transfer_id,
                        lt.posting_type,
                        lt.reverses_ledger_transaction_id,

                        t.sender_account_id,
                        t.recipient_account_id,
                        t.amount_minor,

                        COUNT(le.id) AS entry_count,

                        COALESCE(
                            SUM(le.amount_delta_minor), 0
                        ) AS net_amount,

                        COALESCE(
                            SUM(le.amount_delta_minor)
                            FILTER (
                                WHERE le.account_id = t.sender_account_id
                            ), 0
                        ) AS sender_delta,

                        COALESCE(
                            SUM(le.amount_delta_minor)
                            FILTER (
                                WHERE le.account_id = t.recipient_account_id
                            ), 0
                        ) AS recipient_delta,

                        original.id AS original_id,
                        original.transfer_id AS original_transfer_id,
                        original.posting_type AS original_posting_type

                    FROM ledger_transactions lt

                    JOIN transfers t
                        ON t.id = lt.transfer_id

                    LEFT JOIN ledger_entries le
                        ON le.ledger_transaction_id = lt.id

                    LEFT JOIN ledger_transactions original
                        ON original.id =
                           lt.reverses_ledger_transaction_id

                    GROUP BY
                        lt.id,
                        t.sender_account_id,
                        t.recipient_account_id,
                        t.amount_minor,
                        original.id,
                        original.transfer_id,
                        original.posting_type
                )

                SELECT
                    'INVALID_LEDGER_GROUP' AS issue_code,
                    id AS reference_id,

                    CONCAT(
                        'Transfer: ', transfer_id,
                        ', Posting type: ', posting_type,
                        ', Entries: ', entry_count,
                        ', Net amount: ', net_amount,
                        ', Sender delta: ', sender_delta,
                        ', Recipient delta: ', recipient_delta
                    ) AS details

                FROM grouped

                WHERE
                    entry_count <> 2

                    OR net_amount <> 0

                    OR (
                        posting_type = 'ORIGINAL'
                        AND (
                            sender_delta <> -amount_minor
                            OR recipient_delta <> amount_minor
                            OR reverses_ledger_transaction_id IS NOT NULL
                        )
                    )

                    OR (
                        posting_type = 'REVERSAL'
                        AND (
                            sender_delta <> amount_minor
                            OR recipient_delta <> -amount_minor
                            OR original_id IS NULL
                            OR original_transfer_id
                                IS DISTINCT FROM transfer_id
                            OR original_posting_type
                                IS DISTINCT FROM 'ORIGINAL'
                        )
                    )
                """;

        return jdbc.query(
                sql,
                new MapSqlParameterSource(),
                ISSUE_MAPPER
        );
    }


    /*
     * 4. Find transfers whose status doesn't agree
     * with their ledger postings.
     */
    @Transactional(readOnly = true)
    public List<ReconciliationIssue> findTransferPostingStateMismatches() {

        String sql = """
                WITH posting_counts AS (

                    SELECT
                        t.id,
                        t.status,

                        COUNT(lt.id) FILTER (
                            WHERE lt.posting_type = 'ORIGINAL'
                        ) AS original_count,

                        COUNT(lt.id) FILTER (
                            WHERE lt.posting_type = 'REVERSAL'
                        ) AS reversal_count

                    FROM transfers t

                    LEFT JOIN ledger_transactions lt
                        ON lt.transfer_id = t.id

                    GROUP BY t.id, t.status
                )

                SELECT
                    'TRANSFER_POSTING_STATE_MISMATCH' AS issue_code,
                    id AS reference_id,

                    CONCAT(
                        'Status: ', status,
                        ', Original postings: ', original_count,
                        ', Reversal postings: ', reversal_count
                    ) AS details

                FROM posting_counts

                WHERE
                    (
                        status = 'COMPLETED'
                        AND (
                            original_count <> 1
                            OR reversal_count <> 0
                        )
                    )

                    OR (
                        status = 'REVERSED'
                        AND (
                            original_count <> 1
                            OR reversal_count <> 1
                        )
                    )

                    OR (
                        status NOT IN ('COMPLETED', 'REVERSED')
                        AND (
                            original_count <> 0
                            OR reversal_count <> 0
                        )
                    )
                """;

        return jdbc.query(
                sql,
                new MapSqlParameterSource(),
                ISSUE_MAPPER
        );
    }
}
