package com.loanpathfinder.audit;

import com.loanpathfinder.persistence.AuditEntry;
import com.loanpathfinder.persistence.AuditEntryRepository;
import java.time.Clock;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.stereotype.Service;

/** Module: audit. Writes, searches, and exports audit entries (FR-006, FR-010, NFR-002). */
@Service
public class AuditLog {

    private final AuditEntryRepository repository;
    private final Clock clock;
    private final AtomicLong sequence = new AtomicLong();

    public AuditLog(AuditEntryRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    /** Appends one entry stamped with clock.instant(). Must run inside the caller's transaction. */
    public AuditEntry append(AuditEvent event) {
        AuditEntry entry = new AuditEntry(sequence.incrementAndGet(), clock.instant(), event.actor(),
                event.applicationId(), event.action(), event.ruleSetVersion(),
                event.beforeData(), event.afterData(), event.comment());
        return repository.insert(entry);
    }

    /** All entries for one application, oldest first (FR-006). */
    public List<AuditEntry> trail(String applicationId) {
        return repository.findAll().stream()
                .filter(e -> applicationId.equals(e.applicationId()))
                .sorted(Comparator.comparingLong(AuditEntry::sequence))
                .toList();
    }

    /** Entries matching every non-null filter, oldest first (FR-010). */
    public List<AuditEntry> search(AuditQuery query) {
        throw new UnsupportedOperationException("Not implemented: AuditLog.search");
    }

    /** CSV of every field of each matching entry; cells starting with =, +, -, @ are escaped (FR-010). */
    public String exportCsv(AuditQuery query) {
        throw new UnsupportedOperationException("Not implemented: AuditLog.exportCsv");
    }
}
