package in.mahametro.competency.development;

import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface IdpResourceRepository extends JpaRepository<IdpResource, Long> {

    List<IdpResource> findAllByOrderByCompetencyCodeAscCreatedAtDesc();

    List<IdpResource> findByCompetencyCodeInOrCompetencyCodeIsNullOrderByCompetencyCodeDescCreatedAtDesc(
            Collection<String> competencyCodes);

    List<IdpResource> findByCompetencyCodeOrCompetencyCodeIsNullOrderByCompetencyCodeDescCreatedAtDesc(
            String competencyCode);
}
