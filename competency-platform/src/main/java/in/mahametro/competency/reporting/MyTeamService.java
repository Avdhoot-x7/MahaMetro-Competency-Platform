package in.mahametro.competency.reporting;

import in.mahametro.competency.access.EmployeeRole;
import in.mahametro.competency.access.EmployeeRoleRepository;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.EmployeeRepository;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * "My team" means the people who report to you directly:
 * a supervisor's team is their staff, an HoD's team is their supervisors, and an executive's team is the HoDs
 * (if nobody reports to the executive directly, every HoD is shown, one per department).
 */
@Service
public class MyTeamService {

    public record Member(Employee employee, long teamSize, String readiness, Double indexPct, String testOutcome) {}

    private final EmployeeRepository employees;
    private final EmployeeRoleRepository roles;
    private final ProfileSummaryRepository summaries;

    public MyTeamService(EmployeeRepository employees, EmployeeRoleRepository roles, ProfileSummaryRepository summaries) {
        this.employees = employees;
        this.roles = roles;
        this.summaries = summaries;
    }

    @Transactional(readOnly = true)
    public List<Member> directReports(Employee me, boolean executive) {
        List<Employee> people = new ArrayList<>(employees.findByReportingOfficerAndActiveTrue(me.getEmpId()).stream()
                .filter(e -> !e.isSystemAdmin()).toList());
        if (people.isEmpty() && executive) {
            Set<Long> ids = new LinkedHashSet<>();
            for (EmployeeRole r : roles.findByRoleCode("hod")) ids.add(r.getEmployeeId());
            people.addAll(employees.findAllById(ids).stream()
                    .filter(Employee::isActive).filter(e -> !e.getId().equals(me.getId())).toList());
        }
        Map<Long, ProfileSummary> sum = new HashMap<>();
        summaries.findAllById(people.stream().map(Employee::getId).toList()).forEach(s -> sum.put(s.getEmployeeId(), s));
        List<Member> out = new ArrayList<>();
        for (Employee e : people) {
            ProfileSummary s = sum.get(e.getId());
            out.add(new Member(e, employees.countByReportingOfficerAndActiveTrue(e.getEmpId()),
                    s != null ? s.getReadiness() : null, s != null ? s.getIndexPct() : null,
                    s != null ? s.getTestOutcome() : null));
        }
        out.sort(Comparator.comparing((Member m) -> m.employee().getDepartment() == null ? "" : m.employee().getDepartment())
                .thenComparing(m -> m.employee().getNameEn(), String.CASE_INSENSITIVE_ORDER));
        return out;
    }
}
