package in.mahametro.competency.questions;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface QuestionRepository extends JpaRepository<Question, Long> {

    Page<Question> findByStatus(String status, Pageable pageable);

    boolean existsByCode(String code);

    List<Question> findByCompetencyCodeOrderByIdAsc(String competencyCode);

    Page<Question> findByStatusIn(Collection<String> statuses, Pageable pageable);

    Page<Question> findByTopicNo(String topicNo, Pageable pageable);

    Page<Question> findByTopicNoAndStatus(String topicNo, String status, Pageable pageable);

    Page<Question> findByTopicNoAndStatusIn(String topicNo, Collection<String> statuses, Pageable pageable);

    List<Question> findByStatus(String status);

    List<Question> findByStatusInOrderByIdDesc(Collection<String> statuses);

    List<Question> findByCompetencyCodeAndStatus(String competencyCode, String status);

    List<Question> findByTopicNoOrderByIdDesc(String topicNo);

    List<Question> findByTopicNoAndStatus(String topicNo, String status);

    List<Question> findByTopicNoAndStatusInOrderByIdDesc(String topicNo, Collection<String> statuses);

    long countByTopicNoAndStatus(String topicNo, String status);

    long countByTopicNoAndStatusIn(String topicNo, Collection<String> statuses);

    long countByStatus(String status);

    long countByStatusIn(Collection<String> statuses);

    long countByAuthorEmpIdAndStatus(String authorEmpId, String status);

    Optional<Question> findFirstByCompetencyCodeAndTopicNoOrderByIdAsc(String competencyCode, String topicNo);

    boolean existsByCompetencyCodeAndTopicNoAndVariationNoAndStatusNot(String competencyCode, String topicNo,
            int variationNo, String status);

    List<Question> findByMediaRefOrSolutionMedia(String mediaRef, String solutionMedia);

    List<Question> findByCompetencyCode(String competencyCode);

    List<Question> findByCompetencyCodeAndTargetLevel(String competencyCode, int targetLevel);

    List<Question> findByPassageIdOrderByPassageOrderAsc(String passageId);

    @org.springframework.data.jpa.repository.Query("""
            SELECT q FROM Question q
            WHERE (:topicNo = '' OR q.topicNo = :topicNo)
              AND (:filterByStatuses = false OR q.status IN :statuses)
              AND (:qLower = '' OR LOWER(q.code) LIKE CONCAT('%', :qLower, '%')
                   OR ((q.pool = 'practice' OR q.status NOT IN ('APPROVED', 'RETIRED'))
                       AND (LOWER(q.stemEn) LIKE CONCAT('%', :qLower, '%')
                            OR LOWER(COALESCE(q.stemMr, '')) LIKE CONCAT('%', :qLower, '%')))
                   OR LOWER(q.competencyCode) LIKE CONCAT('%', :qLower, '%'))
            """)
    Page<Question> searchBank(@org.springframework.data.repository.query.Param("topicNo") String topicNo,
                              @org.springframework.data.repository.query.Param("filterByStatuses") boolean filterByStatuses,
                              @org.springframework.data.repository.query.Param("statuses") Collection<String> statuses,
                              @org.springframework.data.repository.query.Param("qLower") String qLower,
                              Pageable pageable);
}
