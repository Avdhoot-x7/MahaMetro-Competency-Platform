package in.mahametro.competency.core;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Hands out serial numbers that are never repeated, one counter per key (table numbering_sequence).
 * The row is locked while it is read and moved on, so two servers or two requests at once can never
 * get the same number. Each number is taken in its own short transaction: a paper that later fails
 * leaves a gap, which is fine, but a number is never given twice.
 */
@Service
public class NumberingService {

    private final JdbcTemplate jdbc;

    public NumberingService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public long next(String key) {
        Long current = lockedValue(key);
        if (current == null) {
            try {
                jdbc.update("INSERT INTO numbering_sequence (seq_key, next_value) VALUES (?, 1)", key);
            } catch (DataIntegrityViolationException raced) {
                // Another request created the counter at the same moment; use theirs.
            }
            current = lockedValue(key);
            if (current == null) {
                throw new IllegalStateException("Could not create serial counter " + key);
            }
        }
        jdbc.update("UPDATE numbering_sequence SET next_value = ? WHERE seq_key = ?", current + 1, key);
        return current;
    }

    private Long lockedValue(String key) {
        return jdbc.query("SELECT next_value FROM numbering_sequence WHERE seq_key = ? FOR UPDATE",
                rs -> rs.next() ? rs.getLong(1) : null, key);
    }
}
