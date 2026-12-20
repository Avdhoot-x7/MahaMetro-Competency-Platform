package in.mahametro.competency.access;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface EmployeeRoleRepository extends JpaRepository<EmployeeRole, Long> {

    List<EmployeeRole> findByEmployeeId(Long employeeId);

    List<EmployeeRole> findByRoleCode(String roleCode);

    boolean existsByEmployeeIdAndRoleCodeAndScopeTypeAndScopeValue(Long employeeId, String roleCode, String scopeType, String scopeValue);

    @org.springframework.data.jpa.repository.Query("SELECT COUNT(DISTINCT er.employeeId) FROM EmployeeRole er WHERE er.roleCode = :roleCode")
    long countDistinctEmployeesByRoleCode(@org.springframework.data.repository.query.Param("roleCode") String roleCode);
}
