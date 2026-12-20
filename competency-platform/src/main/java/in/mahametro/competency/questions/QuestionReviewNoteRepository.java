package in.mahametro.competency.questions;

import java.time.LocalDateTime;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface QuestionReviewNoteRepository extends JpaRepository<QuestionReviewNote, Long> {

    List<QuestionReviewNote> findByQuestionIdOrderByIdAsc(Long questionId);

    List<QuestionReviewNote> findByCompetencyCodeAndCreatedAtAfterOrderByIdDesc(String competencyCode, LocalDateTime after);

    List<QuestionReviewNote> findByCreatedAtAfter(LocalDateTime after);
}
