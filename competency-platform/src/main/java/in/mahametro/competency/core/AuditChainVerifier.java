package in.mahametro.competency.core;

import java.util.List;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Re-computes every fingerprint in the audit trail and checks each line points at the one before it.
 * Reads in pages of 1,000 lines so it works on a trail of millions of lines.
 */
@Service
public class AuditChainVerifier {

    /** Result in plain words. brokenAtId is null when the chain is intact. */
    public record Result(boolean intact, long checked, long unchainedOlderLines, Long brokenAtId, String message) {}

    private final AuditLogRepository logs;
    private final AuditChainHeadRepository heads;

    public AuditChainVerifier(AuditLogRepository logs, AuditChainHeadRepository heads) {
        this.logs = logs;
        this.heads = heads;
    }

    @Transactional(readOnly = true)
    public Result verify() {
        long checked = 0;
        long unchained = 0;
        String expectedPrev = null; // null until the first chained line is met
        Long lastChainedId = null;
        int page = 0;
        while (true) {
            List<AuditLog> batch = logs.findAll(PageRequest.of(page++, 1000, Sort.by("id"))).getContent();
            if (batch.isEmpty()) break;
            for (AuditLog l : batch) {
                if (l.getRowHash() == null || l.getRowHash().isEmpty()) {
                    if (expectedPrev == null) {
                        unchained++;          // written before the chain was switched on
                        continue;
                    }
                    return broken(checked, unchained, l.getId(), "Line " + l.getId() + " has no fingerprint, but lines before it do. It was inserted or altered outside the application.");
                }
                if (expectedPrev != null && !expectedPrev.equals(l.getPrevHash())) {
                    return broken(checked, unchained, l.getId(), "Line " + l.getId() + " does not follow line " + lastChainedId + ". A line between them was deleted or changed.");
                }
                String recomputed = AuditService.fingerprint(l.getPrevHash(), l.getAt(), l.getActor(), l.getAction(),
                        l.getEntity(), l.getEntityId(), l.getDetail());
                if (!recomputed.equals(l.getRowHash())) {
                    return broken(checked, unchained, l.getId(), "Line " + l.getId() + " was changed after it was written.");
                }
                expectedPrev = l.getRowHash();
                lastChainedId = l.getId();
                checked++;
            }
        }
        AuditChainHead head = heads.findById(1).orElse(null);
        if (head != null && head.getLastId() != null && head.getLastId() > 0
                && (lastChainedId == null || !head.getLastId().equals(lastChainedId))) {
            return broken(checked, unchained, head.getLastId(), "The newest audit lines (after line " + lastChainedId + ") are missing.");
        }
        return new Result(true, checked, unchained, null,
                "All " + checked + " chained audit lines are intact." + (unchained > 0 ? " " + unchained + " older lines were written before the chain was switched on." : ""));
    }

    private static Result broken(long checked, long unchained, Long id, String msg) {
        return new Result(false, checked, unchained, id, msg);
    }
}
