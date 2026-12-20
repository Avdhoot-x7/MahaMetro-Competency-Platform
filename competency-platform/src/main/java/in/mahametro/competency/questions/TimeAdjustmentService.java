package in.mahametro.competency.questions;

import in.mahametro.competency.core.AuditService;
import in.mahametro.competency.delivery.Attempt;
import in.mahametro.competency.delivery.AttemptItem;
import in.mahametro.competency.delivery.AttemptItemRepository;
import in.mahametro.competency.delivery.AttemptRepository;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Gives a question more time when nobody answers it.
 * The starting time and the step come from the dod_timing table (one row per DoD). After at least
 * min_presentations submitted attempts have shown the question since its last change, and not one of those
 * people answered it, the question's time goes up by step_seconds (never past max_seconds).
 * Runs after every submitted attempt, only for the questions in that attempt.
 */
@Service
public class TimeAdjustmentService {

    private static final Logger log = LoggerFactory.getLogger(TimeAdjustmentService.class);

    public record DodTiming(int dod, int baseSeconds, int stepSeconds, int maxSeconds, int minPresentations) {}

    private final JdbcTemplate jdbc;
    private final QuestionRepository questions;
    private final AttemptItemRepository items;
    private final AttemptRepository attempts;
    private final AuditService audit;
    private volatile Map<Integer, DodTiming> cache;

    public TimeAdjustmentService(JdbcTemplate jdbc, QuestionRepository questions, AttemptItemRepository items,
                                 AttemptRepository attempts, AuditService audit) {
        this.jdbc = jdbc;
        this.questions = questions;
        this.items = items;
        this.attempts = attempts;
        this.audit = audit;
    }

    public Map<Integer, DodTiming> timings() {
        if (cache == null) {
            Map<Integer, DodTiming> m = new HashMap<>();
            try {
                jdbc.query("SELECT dod, base_seconds, step_seconds, max_seconds, min_presentations FROM dod_timing",
                        rs -> { m.put(rs.getInt(1), new DodTiming(rs.getInt(1), rs.getInt(2), rs.getInt(3), rs.getInt(4), rs.getInt(5))); });
            } catch (RuntimeException ex) {
                log.warn("dod_timing not readable: {}", ex.getMessage());
            }
            cache = m;
        }
        return cache;
    }

    /** Starting time for a new question of this DoD (falls back to 60 s). */
    public int baseSecondsFor(Integer dod) {
        DodTiming t = dod == null ? null : timings().get(dod);
        return t != null ? t.baseSeconds() : 60;
    }

    /** Checks every question in one submitted attempt. Returns how many questions got more time. */
    @Transactional
    public int reviewAttempt(Long attemptId) {
        int bumped = 0;
        for (AttemptItem it : items.findByAttemptId(attemptId)) {
            try {
                if (reviewQuestion(it.getQuestionId())) bumped++;
            } catch (RuntimeException ex) {
                log.warn("Time review skipped for question {}: {}", it.getQuestionId(), ex.getMessage());
            }
        }
        return bumped;
    }

    @Transactional
    public boolean reviewQuestion(Long questionId) {
        Question q = questions.findById(questionId).orElse(null);
        if (q == null) return false;
        int dod = q.getDod() != null ? q.getDod() : Math.max(1, Math.min(5, q.getTargetLevel()));
        DodTiming t = timings().get(dod);
        if (t == null) return false;
        if (q.getTimeSeconds() >= t.maxSeconds()) return false;

        LocalDateTime since = q.getTimeAdjustedAt();
        List<AttemptItem> shown = items.findByQuestionId(questionId);
        Set<Long> attemptIds = shown.stream().map(AttemptItem::getAttemptId).collect(Collectors.toSet());
        Map<Long, Attempt> done = attempts.findAllById(attemptIds).stream()
                .filter(a -> a.getSubmittedAt() != null && !a.isInProgress()
                        && !Attempt.STATUS_VOID.equalsIgnoreCase(a.getStatus())
                        && (since == null || a.getSubmittedAt().isAfter(since)))
                .collect(Collectors.toMap(Attempt::getId, a -> a));
        List<AttemptItem> counted = shown.stream().filter(i -> done.containsKey(i.getAttemptId())).toList();
        if (counted.size() < t.minPresentations()) return false;
        boolean anyAnswered = counted.stream().anyMatch(TimeAdjustmentService::answered);
        if (anyAnswered) return false;

        int newSeconds = Math.min(t.maxSeconds(), q.getTimeSeconds() + t.stepSeconds());
        int old = q.getTimeSeconds();
        q.bumpTime(newSeconds);
        questions.save(q);
        audit.record("system", "question_time_increased", "question", q.getId().toString(),
                "No one answered in " + counted.size() + " attempts: " + old + "s -> " + newSeconds + "s (DoD " + dod + ")");
        return true;
    }

    static boolean answered(AttemptItem i) {
        return i.getAnsweredAt() != null
                || (i.getSelectedOptions() != null && !i.getSelectedOptions().isBlank())
                || (i.getAnsweredText() != null && !i.getAnsweredText().isBlank())
                || i.getResponseMediaId() != null;
    }
}
