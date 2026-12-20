package in.mahametro.competency.framework;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CompetencyTopicRepository extends JpaRepository<CompetencyTopic, Long> {

    List<CompetencyTopic> findBySubCompetencyCodeOrderByCodeAsc(String subCompetencyCode);

    long countBySubCompetencyCodeAndParentIdIsNull(String subCompetencyCode);

    long countByParentId(Long parentId);

    boolean existsByCode(String code);
}
