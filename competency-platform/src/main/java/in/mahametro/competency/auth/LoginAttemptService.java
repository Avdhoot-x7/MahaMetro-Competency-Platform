package in.mahametro.competency.auth;

import in.mahametro.competency.core.AuditService;
import in.mahametro.competency.employees.EmployeeRepository;
import java.time.LocalDateTime;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Locks an account for a while after several wrong passwords in a row. */
@Service
public class LoginAttemptService {

    public static final int MAX_FAILURES = 5;
    public static final int LOCK_MINUTES = 15;

    private final EmployeeRepository employees;
    private final AuditService audit;

    private in.mahametro.competency.profile.ActivityService activity;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setActivity(in.mahametro.competency.profile.ActivityService activity) {
        this.activity = activity;
    }

    public LoginAttemptService(EmployeeRepository employees, AuditService audit) {
        this.employees = employees;
        this.audit = audit;
    }

    @Transactional
    public void failed(String empId) {
        if (empId == null || empId.trim().isEmpty()) {
            return;
        }
        String cleanId = empId.trim();
        employees.findByEmpId(cleanId).ifPresent(employee -> {
            int failures = employee.getFailedLogins() + 1;
            if (failures >= MAX_FAILURES) {
                employee.setFailedLogins(0);
                employee.setLockedUntil(LocalDateTime.now().plusMinutes(LOCK_MINUTES));
                audit.record(employee.getEmpId(), "account_locked", "employee", employee.getEmpId(), MAX_FAILURES + " wrong passwords");
            } else {
                employee.setFailedLogins(failures);
            }
            employees.save(employee);
        });
    }

    @Transactional
    public void succeeded(String empId) {
        if (empId == null || empId.trim().isEmpty()) {
            return;
        }
        employees.findByEmpId(empId.trim()).ifPresent(employee -> {
            employee.setFailedLogins(0);
            employee.setLockedUntil(null);
            employee.setLastLogin(LocalDateTime.now());
            employees.save(employee);
            if (activity != null) activity.bump(employee.getId(), "login");
        });
    }
}
