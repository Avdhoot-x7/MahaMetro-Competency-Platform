package in.mahametro.competency.scoring;

import in.mahametro.competency.core.AuditService;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.EmployeeRepository;
import in.mahametro.competency.reporting.ReportingService;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Team scoring and result publishing.
 * <ol>
 *   <li>Test results arrive as pending (not visible to the employee as final).</li>
 *   <li>The supervisor gives each team member a work score out of 10 with a remark, then sends the scored
 *       ones to the HoD. Unscored people do not hold anyone else up.</li>
 *   <li>The HoD sees each supervisor with "scored X of Y", reads the scores, can send any back with a comment,
 *       and publishes the rest. Publishing releases that person's pending test results and updates their profile.</li>
 * </ol>
 * If someone changes supervisor or department while their score is still open, the open score is voided
 * (kept for history) and the new supervisor scores them; their pending test results simply stay pending.
 */
@Service
public class TeamScoringService {

    static final List<String> OPEN = List.of(TeamRating.SCORED, TeamRating.SUBMITTED, TeamRating.SENT_BACK);

    public record MemberRow(Employee employee, boolean hasNewResult, Double testScore, TeamRating rating) {
        public String state() {
            if (rating == null) return hasNewResult ? "To score" : "No new result";
            return switch (rating.getStatus()) {
                case TeamRating.SCORED -> "Scored, not sent";
                case TeamRating.SUBMITTED -> "With HoD";
                case TeamRating.SENT_BACK -> "Sent back";
                default -> rating.getStatus();
            };
        }
    }

    public record SupervisorGroup(String supervisorEmpId, String supervisorName, String designation,
                                  List<MemberRow> members) {
        public long total() { return members.size(); }
        public long submitted() { return members.stream().filter(m -> m.rating() != null
                && TeamRating.SUBMITTED.equals(m.rating().getStatus())).count(); }
        public long sentBack() { return members.stream().filter(m -> m.rating() != null
                && TeamRating.SENT_BACK.equals(m.rating().getStatus())).count(); }
    }

    private final TeamRatingRepository ratings;
    private final EmployeeRepository employees;
    private final CompetencyScoreRepository scores;
    private final ModerationService release;
    private final ReportingService reporting;
    private final AuditService audit;

    public TeamScoringService(TeamRatingRepository ratings, EmployeeRepository employees,
                              CompetencyScoreRepository scores, ModerationService release,
                              ReportingService reporting, AuditService audit) {
        this.ratings = ratings;
        this.employees = employees;
        this.scores = scores;
        this.release = release;
        this.reporting = reporting;
        this.audit = audit;
    }

    // ---------------------------------------------------------------- supervisor

    @Transactional
    public List<MemberRow> team(Employee supervisor) {
        List<Employee> members = employees.findByReportingOfficerAndActiveTrueAndAssesseeTrue(supervisor.getEmpId());
        return rows(members);
    }

    @Transactional
    public void score(Employee supervisor, Long employeeId, int workScore, String remark) {
        Employee member = requireMember(supervisor, employeeId);
        if (workScore < 1 || workScore > 10) {
            throw new IllegalArgumentException("Work score must be between 1 and 10.");
        }
        TeamRating r = openRating(member).orElse(null);
        if (r != null && TeamRating.SUBMITTED.equals(r.getStatus())) {
            throw new IllegalStateException(member.getNameEn() + " is already with the HoD.");
        }
        if (r == null) {
            r = new TeamRating(member.getId(), supervisor.getEmpId(), member.getDepartment());
        }
        r.score(workScore, remark);
        ratings.save(r);
        audit.record(supervisor.getEmpId(), "team_score_saved", "employee", member.getEmpId(),
                "work score " + workScore + "/10");
    }

    /** Sends every saved (or re-scored after send-back) score in the supervisor's team to the HoD. */
    @Transactional
    public int submit(Employee supervisor) {
        int n = 0;
        for (MemberRow row : team(supervisor)) {
            TeamRating r = row.rating();
            if (r != null && TeamRating.SCORED.equals(r.getStatus())) {
                r.submit();
                ratings.save(r);
                n++;
            }
        }
        if (n > 0) {
            audit.record(supervisor.getEmpId(), "team_scores_submitted", "employee", supervisor.getEmpId(),
                    n + " score(s) sent to HoD");
        }
        return n;
    }

    // ---------------------------------------------------------------- HoD

    /** Supervisors in the HoD's department(s), each with their team and how many are scored. */
    @Transactional
    public List<SupervisorGroup> departmentGroups(Employee hod, String deptFilter) {
        Set<String> allowed = release.resolveAllowedDepartments(hod);
        List<Employee> staff = employees.findByActiveTrueAndAssesseeTrue().stream()
                .filter(e -> !e.isSystemAdmin())
                .filter(e -> allowed == null || allowed.stream().anyMatch(d -> d.equalsIgnoreCase(safe(e.getDepartment()))))
                .filter(e -> deptFilter == null || deptFilter.isBlank() || deptFilter.equalsIgnoreCase(safe(e.getDepartment())))
                .filter(e -> !e.getId().equals(hod.getId()))
                .toList();
        List<MemberRow> rows = rows(staff);
        Map<String, List<MemberRow>> bySup = new LinkedHashMap<>();
        for (MemberRow row : rows) {
            String sup = safe(row.employee().getReportingOfficer());
            bySup.computeIfAbsent(sup, k -> new ArrayList<>()).add(row);
        }
        Map<String, Employee> supMap = new HashMap<>();
        for (String code : bySup.keySet()) {
            if (!code.isEmpty()) employees.findByEmpId(code).ifPresent(e -> supMap.put(code, e));
        }
        List<SupervisorGroup> groups = new ArrayList<>();
        bySup.forEach((code, list) -> {
            Employee s = supMap.get(code);
            list.sort(Comparator.comparing(m -> m.employee().getNameEn(), String.CASE_INSENSITIVE_ORDER));
            groups.add(new SupervisorGroup(code,
                    s != null ? s.getNameEn() : (code.isEmpty() ? "No supervisor set" : code),
                    s != null ? safe(s.getDesignation()) : "", list));
        });
        groups.sort(Comparator.comparing(SupervisorGroup::submitted).reversed()
                .thenComparing(SupervisorGroup::supervisorName, String.CASE_INSENSITIVE_ORDER));
        return groups;
    }

    @Transactional
    public void sendBack(Employee hod, Long ratingId, String comment) {
        TeamRating r = ratings.findById(ratingId).orElseThrow(() -> new IllegalArgumentException("Score not found."));
        Employee member = employees.findById(r.getEmployeeId()).orElseThrow();
        checkHodScope(hod, member);
        if (!TeamRating.SUBMITTED.equals(r.getStatus())) {
            throw new IllegalStateException("Only scores waiting with the HoD can be sent back.");
        }
        if (comment == null || comment.isBlank()) {
            throw new IllegalArgumentException("Write a comment so the supervisor knows what to change.");
        }
        r.sendBack(hod.getEmpId(), comment);
        ratings.save(r);
        audit.record(hod.getEmpId(), "team_score_sent_back", "employee", member.getEmpId(), comment.trim());
    }

    /** Publishes every submitted score of one supervisor's team (or one person if ratingId is given). */
    @Transactional
    public int publish(Employee hod, String supervisorEmpId, Long ratingId, String comment) {
        List<TeamRating> targets = new ArrayList<>();
        if (ratingId != null) {
            ratings.findById(ratingId).ifPresent(targets::add);
        } else {
            List<Employee> team = employees.findByReportingOfficerAndActiveTrueAndAssesseeTrue(safe(supervisorEmpId));
            List<Long> ids = team.stream().map(Employee::getId).toList();
            if (!ids.isEmpty()) {
                targets.addAll(ratings.findByEmployeeIdInAndStatusIn(ids, List.of(TeamRating.SUBMITTED)));
            }
        }
        int n = 0;
        for (TeamRating r : targets) {
            if (!TeamRating.SUBMITTED.equals(r.getStatus())) continue;
            Employee member = employees.findById(r.getEmployeeId()).orElse(null);
            if (member == null) continue;
            if (!Objects.equals(safe(member.getReportingOfficer()), r.getSupervisorEmpId())) {
                r.voidIt();               // moved since scoring: never publish against the wrong team
                ratings.save(r);
                continue;
            }
            checkHodScope(hod, member);
            r.publish(hod.getEmpId(), comment);
            ratings.save(r);
            release.releaseEmployeeCycle(member.getId(), "", hod,
                    "Published with work score " + r.getWorkScore() + "/10");
            reporting.refreshSummary(member.getId());
            n++;
        }
        if (n > 0) {
            audit.record(hod.getEmpId(), "team_results_published", "employee", safe(supervisorEmpId),
                    n + " result(s) published");
        }
        return n;
    }

    // ---------------------------------------------------------------- shared

    /** Latest published work score for a person, or null. Shown on their profile. */
    @Transactional(readOnly = true)
    public TeamRating latestPublished(Long employeeId) {
        return ratings.findByEmployeeIdOrderByIdDesc(employeeId).stream()
                .filter(r -> TeamRating.PUBLISHED.equals(r.getStatus())).findFirst().orElse(null);
    }

    /** Call when someone's supervisor or department changes: voids an open score so nothing conflicts. */
    @Transactional
    public void onEmployeeMoved(Employee e) {
        for (TeamRating r : ratings.findByEmployeeIdAndStatusIn(e.getId(), OPEN)) {
            if (moved(r, e)) {
                r.voidIt();
                ratings.save(r);
                audit.record("system", "team_score_voided", "employee", e.getEmpId(),
                        "supervisor/department changed before publishing");
            }
        }
    }

    private List<MemberRow> rows(List<Employee> members) {
        if (members.isEmpty()) return List.of();
        List<Long> ids = members.stream().map(Employee::getId).toList();
        Map<Long, TeamRating> open = new HashMap<>();
        for (TeamRating r : ratings.findByEmployeeIdInAndStatusIn(ids, OPEN)) {
            Employee e = members.stream().filter(m -> m.getId().equals(r.getEmployeeId())).findFirst().orElse(null);
            if (e != null && moved(r, e)) {
                r.voidIt();
                ratings.save(r);
                continue;
            }
            open.merge(r.getEmployeeId(), r, (a, b) -> a.getId() > b.getId() ? a : b);
        }
        Map<Long, List<CompetencyScore>> pending = scores.findByEmployeeIdInOrderByIdAsc(ids).stream()
                .filter(s -> CompetencyScore.MOD_PENDING.equalsIgnoreCase(s.getModerationStatus()))
                .collect(Collectors.groupingBy(CompetencyScore::getEmployeeId));
        List<MemberRow> out = new ArrayList<>();
        for (Employee e : members) {
            List<CompetencyScore> p = pending.getOrDefault(e.getId(), List.of());
            Double test = p.stream()
                    .filter(s -> "knowledge".equalsIgnoreCase(s.getMethod()) || "sjt".equalsIgnoreCase(s.getMethod()))
                    .mapToDouble(s -> s.getScore().doubleValue()).average().stream().boxed().findFirst()
                    .map(v -> Math.round(v * 10) / 10.0).orElse(null);
            out.add(new MemberRow(e, !p.isEmpty(), test, open.get(e.getId())));
        }
        out.sort(Comparator.comparing(m -> m.employee().getNameEn(), String.CASE_INSENSITIVE_ORDER));
        return out;
    }

    private java.util.Optional<TeamRating> openRating(Employee e) {
        return ratings.findByEmployeeIdAndStatusIn(e.getId(), OPEN).stream()
                .filter(r -> !moved(r, e))
                .max(Comparator.comparing(TeamRating::getId));
    }

    private static boolean moved(TeamRating r, Employee e) {
        return !Objects.equals(r.getSupervisorEmpId(), safe(e.getReportingOfficer()))
                || !safe(r.getDepartment()).equalsIgnoreCase(safe(e.getDepartment()));
    }

    private Employee requireMember(Employee supervisor, Long employeeId) {
        Employee m = employees.findById(employeeId).orElseThrow(() -> new IllegalArgumentException("Employee not found."));
        if (!supervisor.getEmpId().equals(m.getReportingOfficer())) {
            throw new AccessDeniedException("You can only score people in your own team.");
        }
        return m;
    }

    private void checkHodScope(Employee hod, Employee member) {
        Set<String> allowed = release.resolveAllowedDepartments(hod);
        if (allowed == null) return;
        String d = safe(member.getDepartment());
        if (allowed.stream().noneMatch(x -> x.equalsIgnoreCase(d))) {
            throw new AccessDeniedException("You can only publish results inside your own department.");
        }
    }

    private static String safe(String s) {
        return s == null ? "" : s.trim();
    }
}
