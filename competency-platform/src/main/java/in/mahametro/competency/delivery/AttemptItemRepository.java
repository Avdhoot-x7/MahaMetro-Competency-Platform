package in.mahametro.competency.delivery;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface AttemptItemRepository extends JpaRepository<AttemptItem, Long> {

    List<AttemptItem> findByAttemptIdOrderByPositionAsc(Long attemptId);

    Optional<AttemptItem> findByAttemptIdAndPosition(Long attemptId, int position);

    List<AttemptItem> findByQuestionId(Long questionId);

    List<AttemptItem> findByAttemptId(Long attemptId);

    List<AttemptItem> findByAttemptIdIn(java.util.Collection<Long> attemptIds);

    Optional<AttemptItem> findFirstByResponseMediaId(Long responseMediaId);

    long countByQuestionId(Long questionId);

    @Query("SELECT i FROM AttemptItem i WHERE i.isCorrect IS NULL AND ((i.answeredText IS NOT NULL AND TRIM(i.answeredText) <> '') OR i.responseMediaId IS NOT NULL) AND LOWER(i.qtype) IN ('short_text', 'audio_response')")
    List<AttemptItem> findPendingManualGradingItems();

    /** True when this employee has an attempt still in progress whose paper contains the question. */
    @org.springframework.data.jpa.repository.Query("select count(i) > 0 from AttemptItem i, Attempt a "
            + "where i.attemptId = a.id and a.employeeId = :employeeId and a.status = 'IN_PROGRESS' "
            + "and i.questionId in :questionIds")
    boolean existsInOpenAttemptOf(@org.springframework.data.repository.query.Param("employeeId") Long employeeId,
                                  @org.springframework.data.repository.query.Param("questionIds") java.util.Collection<Long> questionIds);
}
