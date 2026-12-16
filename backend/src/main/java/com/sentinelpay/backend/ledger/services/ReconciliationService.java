
package com.sentinelpay.backend.ledger.services;

import com.sentinelpay.backend.ledger.repository.LedgerReconciliationRepository;
import com.sentinelpay.backend.ledger.repository.LedgerReconciliationRepository.ReconciliationIssue;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@Service
public class ReconciliationService {

    private final LedgerReconciliationRepository repository;

    public ReconciliationService(
            LedgerReconciliationRepository repository
    ) {
        this.repository = repository;
    }

    /*
     * Overall reconciliation report.
     */
    public record ReconciliationReport(
            Instant checkedAt,
            long totalLedgerTransactions,
            long totalLedgerEntries,
            List<ReconciliationIssue> issues
    ) {

        public boolean isHealthy() {
            return issues.isEmpty();
        }
    }


    /*
     * Run all reconciliation checks.
     */
    @Transactional(readOnly = true)
    public ReconciliationReport reconcile() {

        List<ReconciliationIssue> issues = new ArrayList<>();

        // Check ledger transaction groups.
        issues.addAll(
                repository.findInvalidLedgerGroups()
        );

        // Check transfer and posting consistency.
        issues.addAll(
                repository.findTransferPostingStateMismatches()
        );

        // Collect database statistics.
        long transactionCount =
                repository.countLedgerTransactions();

        long entryCount =
                repository.countLedgerEntries();

        return new ReconciliationReport(
                Instant.now(),
                transactionCount,
                entryCount,
                List.copyOf(issues)
        );
    }
}
