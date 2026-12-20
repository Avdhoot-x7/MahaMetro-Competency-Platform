package in.mahametro.competency.profile;

import java.time.LocalDate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Counts what a person does each day (logins, result and review pages, development plan pages). */
@Service
public class ActivityService {

    private static final Logger log = LoggerFactory.getLogger(ActivityService.class);

    private final JdbcTemplate jdbc;

    public ActivityService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Adds one to today's counter. Never throws: activity counting must not break the page. */
    public void bump(Long employeeId, String kind) {
        if (employeeId == null || kind == null) return;
        LocalDate today = LocalDate.now();
        try {
            int n = jdbc.update("UPDATE activity_day SET n = n + 1 WHERE employee_id = ? AND activity_date = ? AND kind = ?", employeeId, today, kind);
            if (n == 0) {
                try {
                    jdbc.update("INSERT INTO activity_day (employee_id, activity_date, kind, n) VALUES (?, ?, ?, 1)", employeeId, today, kind);
                } catch (DuplicateKeyException race) {
                    jdbc.update("UPDATE activity_day SET n = n + 1 WHERE employee_id = ? AND activity_date = ? AND kind = ?", employeeId, today, kind);
                }
            }
        } catch (RuntimeException e) {
            log.debug("activity not counted: {}", e.getMessage());
        }
    }
}
