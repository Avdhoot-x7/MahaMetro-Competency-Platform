package in.mahametro.competency.employees;

import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface EmployeeRepository extends JpaRepository<Employee, Long> {

    Optional<Employee> findByEmpId(String empId);

    Optional<Employee> findFirstByEmailIgnoreCase(String email);

    Page<Employee> findByRoleFamilyCodeIsNotNull(Pageable pageable);

    Page<Employee> findByEmpIdContainingIgnoreCaseOrNameEnContainingIgnoreCase(String empId, String nameEn, Pageable pageable);

    java.util.List<Employee> findByDesignationIgnoreCase(String designation);

    java.util.List<Employee> findByReportingOfficerAndActiveTrue(String reportingOfficer);

    java.util.List<Employee> findByDepartmentAndActiveTrue(String department);

    java.util.List<Employee> findByActiveTrue();

    long countByReportingOfficerAndActiveTrue(String reportingOfficer);

    java.util.List<Employee> findByActiveTrueAndAssesseeTrue();

    java.util.List<Employee> findByDepartmentAndActiveTrueAndAssesseeTrue(String department);

    java.util.List<Employee> findByReportingOfficerAndActiveTrueAndAssesseeTrue(String reportingOfficer);

    long countByActiveTrueAndAssesseeTrue();

    @org.springframework.data.jpa.repository.Query("SELECT COUNT(e) FROM Employee e WHERE e.active = false OR (e.lockedUntil IS NOT NULL AND e.lockedUntil > CURRENT_TIMESTAMP)")
    long countInactiveOrLocked();

    @org.springframework.data.jpa.repository.Query("SELECT DISTINCT e.department FROM Employee e WHERE e.department IS NOT NULL AND e.department != '' ORDER BY e.department ASC")
    java.util.List<String> findDistinctDepartments();

    @org.springframework.data.jpa.repository.Query("SELECT DISTINCT e.department FROM Employee e WHERE e.active = true AND e.assessee = true AND e.department IS NOT NULL AND e.department != '' ORDER BY e.department ASC")
    java.util.List<String> findDistinctAssesseeDepartments();

    @org.springframework.data.jpa.repository.Query("SELECT DISTINCT e.reportingOfficer FROM Employee e WHERE e.reportingOfficer IS NOT NULL AND e.reportingOfficer != ''")
    java.util.List<String> findDistinctReportingOfficers();

    /** Active accounts that have never been given a password (for example, fresh from the HR import). */
    @org.springframework.data.jpa.repository.Query("select e from Employee e where e.active = true "
            + "and (e.passwordHash is null or e.passwordHash = '') "
            + "and (:department = '' or e.department = :department) order by e.empId")
    java.util.List<Employee> findActiveWithoutPassword(
            @org.springframework.data.repository.query.Param("department") String department,
            org.springframework.data.domain.Pageable pageable);

    @org.springframework.data.jpa.repository.Query("select count(e) from Employee e where e.active = true "
            + "and (e.passwordHash is null or e.passwordHash = '')")
    long countActiveWithoutPassword();

    /** Row lock on one employee, so two "start test" clicks for the same person run one after the other. */
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("select e from Employee e where e.id = :id")
    Optional<Employee> lockById(@org.springframework.data.repository.query.Param("id") Long id);
}
