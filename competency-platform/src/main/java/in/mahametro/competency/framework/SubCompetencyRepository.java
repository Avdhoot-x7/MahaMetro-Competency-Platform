package in.mahametro.competency.framework;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SubCompetencyRepository extends JpaRepository<SubCompetency, String> {

    List<SubCompetency> findAllByOrderByCompetencyCodeAscSeqAsc();

    List<SubCompetency> findByCompetencyCodeOrderBySeqAsc(String competencyCode);
}
