package in.mahametro.competency.development;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface DevelopmentPlanItemRepository extends JpaRepository<DevelopmentPlanItem, Long> {

    List<DevelopmentPlanItem> findByPlanIdOrderByPriorityAscGapDescCompetencyCodeAsc(Long planId);

    void deleteByPlanId(Long planId);

    @Modifying
    @Query("UPDATE DevelopmentPlanItem i SET i.interventionId = NULL WHERE i.interventionId = :ivId")
    void clearInterventionReferences(@Param("ivId") Long ivId);
}
