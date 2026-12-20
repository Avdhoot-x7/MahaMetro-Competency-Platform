package in.mahametro.competency.framework;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RoleProfileSubRepository extends JpaRepository<RoleProfileSub, Long> {

    List<RoleProfileSub> findByRoleFamilyCode(String roleFamilyCode);

    Optional<RoleProfileSub> findByRoleFamilyCodeAndSubCompetencyCode(String roleFamilyCode, String subCompetencyCode);

    List<RoleProfileSub> findByRoleFamilyCodeAndApprovalStatus(String roleFamilyCode, String approvalStatus);

    long countByApprovalStatus(String approvalStatus);
}
