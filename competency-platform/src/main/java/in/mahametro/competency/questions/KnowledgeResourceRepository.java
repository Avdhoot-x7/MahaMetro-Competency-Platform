package in.mahametro.competency.questions;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface KnowledgeResourceRepository extends JpaRepository<KnowledgeResource, Long> {
    List<KnowledgeResource> findAllByOrderByCreatedAtDesc();
    List<KnowledgeResource> findBySectionKeyOrderByCreatedAtDesc(String sectionKey);
    List<KnowledgeResource> findByDepartmentIgnoreCaseOrderByCreatedAtDesc(String department);
}
