package in.mahametro.competency.scoring;

import in.mahametro.competency.access.AccessService;
import in.mahametro.competency.access.EmployeeRole;
import in.mahametro.competency.access.EmployeeRoleRepository;
import in.mahametro.competency.core.AuditService;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.EmployeeRepository;
import in.mahametro.competency.framework.Competency;
import in.mahametro.competency.framework.CompetencyRepository;
import in.mahametro.competency.reporting.ReportingService;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Departmental Moderation & Calibration Service (Framework §6).
 * Tracks PENDING_MODERATION vs RELEASED result states and flags discrepancies
 * where supervisor rating proficiency differs from objective test level by > 1 level.
 */
@Service
public class ModerationService {

    public record ModerationRow(
            Long scoreId,
            Long employeeId,
            String empId,
            String employeeName,
            String department,
            String competencyCode,
            String competencyName,
            String cycle,
            Double objectiveScore,
            Integer objectiveLevel,
            Double ratingScore,
            Integer ratingLevel,
            Integer levelDiff,
            boolean discrepancyFlagged,
            String moderationStatus,
            String moderationNote,
            String moderatedBy,
            LocalDateTime moderatedAt
    ) {}

    private final CompetencyScoreRepository scoreRepository;
    private final EmployeeRepository employeeRepository;
    private final CompetencyRepository competencyRepository;
    private final ProfileService profileService;
    private final ReportingService reportingService;
    private final AccessService accessService;
    private final EmployeeRoleRepository employeeRoles;
    private final AuditService audit;

    public ModerationService(CompetencyScoreRepository scoreRepository,
                             EmployeeRepository employeeRepository,
                             CompetencyRepository competencyRepository,
                             ProfileService profileService,
                             ReportingService reportingService,
                             AccessService accessService,
                             EmployeeRoleRepository employeeRoles,
                             AuditService audit) {
        this.scoreRepository = scoreRepository;
        this.employeeRepository = employeeRepository;
        this.competencyRepository = competencyRepository;
        this.profileService = profileService;
        this.reportingService = reportingService;
        this.accessService = accessService;
        this.employeeRoles = employeeRoles;
        this.audit = audit;
    }

    /**
     * Evaluates whether the supervisor rating proficiency level differs from objective test proficiency level
     * by more than 1 level for the given (employee, competency, cycle) and updates discrepancy_flagged.
     */
    @Transactional
    public boolean evaluateDiscrepancies(Long employeeId, String competencyCode, String cycle) {
        List<CompetencyScore> group = scoreRepository.findByEmployeeIdAndCompetencyCodeAndCycleOrderByIdAsc(
                employeeId, competencyCode, cycle);
        if (group.isEmpty()) {
            return false;
        }
        CompetencyScore latestRating = null;
        CompetencyScore latestObjective = null;
        for (CompetencyScore cs : group) {
            if ("rating".equalsIgnoreCase(cs.getMethod())) {
                latestRating = cs;
            } else if ("knowledge".equalsIgnoreCase(cs.getMethod()) || "sjt".equalsIgnoreCase(cs.getMethod())) {
                latestObjective = cs;
            }
        }
        boolean flagged = false;
        if (latestRating != null && latestObjective != null) {
            int rLvl = latestRating.getRatingLevel() != null
                    ? latestRating.getRatingLevel()
                    : profileService.scoreToLevel(latestRating.getScore().doubleValue());
            int oLvl = profileService.scoreToLevel(latestObjective.getScore().doubleValue());
            flagged = Math.abs(rLvl - oLvl) > 1;
        }
        for (CompetencyScore cs : group) {
            if (cs.isDiscrepancyFlagged() != flagged) {
                cs.setDiscrepancyFlagged(flagged);
                scoreRepository.save(cs);
            }
        }
        return flagged;
    }

    @Transactional(readOnly = true)
    public List<ModerationRow> listModerationQueue(Employee viewer, String departmentFilter, boolean onlyPending) {
        Set<String> allowedDepts = resolveAllowedDepartments(viewer);
        boolean isOrgScoped = allowedDepts == null;

        List<CompetencyScore> allScores = onlyPending
                ? scoreRepository.findByModerationStatusOrderByRecordedAtDesc(CompetencyScore.MOD_PENDING)
                : scoreRepository.findAll();

        // Also ensure discrepancy items are loaded when onlyPending is true
        Set<String> candidateKeys = new LinkedHashSet<>();
        for (CompetencyScore cs : allScores) {
            candidateKeys.add(cs.getEmployeeId() + "|" + cs.getCompetencyCode() + "|" + cs.getCycle());
        }
        if (candidateKeys.isEmpty()) {
            return List.of();
        }

        Set<Long> empIds = candidateKeys.stream()
                .map(k -> Long.parseLong(k.split("\\|")[0]))
                .collect(Collectors.toSet());
        Map<Long, Employee> empMap = employeeRepository.findAllById(empIds).stream()
                .collect(Collectors.toMap(Employee::getId, e -> e));
        Map<String, Competency> compMap = new HashMap<>();
        competencyRepository.findAll().forEach(c -> compMap.put(c.getCode(), c));

        List<CompetencyScore> fullForEmployees = scoreRepository.findByEmployeeIdInOrderByIdAsc(empIds);
        Map<String, List<CompetencyScore>> grouped = new LinkedHashMap<>();
        for (CompetencyScore cs : fullForEmployees) {
            String key = cs.getEmployeeId() + "|" + cs.getCompetencyCode() + "|" + cs.getCycle();
            if (candidateKeys.contains(key)) {
                grouped.computeIfAbsent(key, k -> new ArrayList<>()).add(cs);
            }
        }

        List<ModerationRow> rows = new ArrayList<>();
        String deptClean = departmentFilter != null ? departmentFilter.trim() : "";

        for (Map.Entry<String, List<CompetencyScore>> entry : grouped.entrySet()) {
            List<CompetencyScore> items = entry.getValue();
            CompetencyScore any = items.get(items.size() - 1);
            Employee emp = empMap.get(any.getEmployeeId());
            if (emp == null || !emp.isAssessee() || emp.isSystemAdmin()) continue;

            String dept = emp.getDepartment() != null ? emp.getDepartment() : "";
            if (!isOrgScoped && !allowedDepts.contains(dept)) continue;
            if (!deptClean.isEmpty() && !deptClean.equalsIgnoreCase(dept)) continue;

            CompetencyScore rating = null;
            CompetencyScore objective = null;
            boolean pending = false;
            boolean discrepancy = false;
            CompetencyScore representative = any;
            for (CompetencyScore cs : items) {
                if ("rating".equalsIgnoreCase(cs.getMethod())) rating = cs;
                else if ("knowledge".equalsIgnoreCase(cs.getMethod()) || "sjt".equalsIgnoreCase(cs.getMethod())) objective = cs;
                if (CompetencyScore.MOD_PENDING.equalsIgnoreCase(cs.getModerationStatus())) {
                    pending = true;
                    representative = cs;
                }
                if (cs.isDiscrepancyFlagged()) discrepancy = true;
            }

            Double objScore = objective != null ? objective.getScore().doubleValue() : null;
            Integer objLvl = objScore != null ? profileService.scoreToLevel(objScore) : null;
            Double ratScore = rating != null ? rating.getScore().doubleValue() : null;
            Integer ratLvl = rating != null
                    ? (rating.getRatingLevel() != null ? rating.getRatingLevel() : profileService.scoreToLevel(ratScore))
                    : null;
            Integer diff = (objLvl != null && ratLvl != null) ? Math.abs(ratLvl - objLvl) : null;
            if (diff != null && diff > 1) discrepancy = true;

            Competency comp = compMap.get(any.getCompetencyCode());
            rows.add(new ModerationRow(
                    representative.getId(),
                    emp.getId(),
                    emp.getEmpId(),
                    emp.getNameEn(),
                    dept,
                    any.getCompetencyCode(),
                    comp != null ? comp.getNameEn() : any.getCompetencyCode(),
                    any.getCycle(),
                    objScore,
                    objLvl,
                    ratScore,
                    ratLvl,
                    diff,
                    discrepancy,
                    pending ? CompetencyScore.MOD_PENDING : CompetencyScore.MOD_RELEASED,
                    representative.getModerationNote(),
                    representative.getModeratedBy(),
                    representative.getModeratedAt()
            ));
        }

        rows.sort(Comparator.comparing(ModerationRow::discrepancyFlagged).reversed()
                .thenComparing(ModerationRow::empId)
                .thenComparing(ModerationRow::competencyCode));
        return rows;
    }

    @Transactional
    public void releaseScoreGroup(Long scoreId, Employee moderator, String note) {
        CompetencyScore anchor = scoreRepository.findById(scoreId)
                .orElseThrow(() -> new IllegalArgumentException("Score record not found: " + scoreId));
        Employee target = employeeRepository.findById(anchor.getEmployeeId())
                .orElseThrow(() -> new IllegalArgumentException("Employee not found: " + anchor.getEmployeeId()));
        enforceDepartmentScope(moderator, target);

        List<CompetencyScore> group = scoreRepository.findByEmployeeIdAndCompetencyCodeAndCycleOrderByIdAsc(
                anchor.getEmployeeId(), anchor.getCompetencyCode(), anchor.getCycle());
        LocalDateTime now = LocalDateTime.now();
        String safeNote = note != null ? note.trim() : "";
        for (CompetencyScore cs : group) {
            cs.setModerationStatus(CompetencyScore.MOD_RELEASED);
            cs.setModeratedBy(moderator.getEmpId());
            cs.setModeratedAt(now);
            cs.setModerationNote(safeNote);
        }
        scoreRepository.saveAll(group);
        reportingService.refreshSummary(target.getId());
        audit.record(moderator.getEmpId(), "moderation_released", "competency_score",
                target.getEmpId() + ":" + anchor.getCompetencyCode() + ":" + anchor.getCycle(),
                safeNote.isEmpty() ? "Calibration confirmed & released" : safeNote);
    }

    /**
     * HoD approval of one practical rating (method practical or rating). Only that score is released: test
     * results in the same competency follow the test-window rule and are not touched here.
     */
    @Transactional
    public CompetencyScore approveRating(Long scoreId, Employee hod) {
        CompetencyScore cs = scoreRepository.findById(scoreId)
                .orElseThrow(() -> new IllegalArgumentException("Rating not found."));
        if (!"practical".equalsIgnoreCase(cs.getMethod()) && !"rating".equalsIgnoreCase(cs.getMethod())) {
            throw new IllegalArgumentException("Only practical ratings need HoD approval.");
        }
        Employee target = employeeRepository.findById(cs.getEmployeeId())
                .orElseThrow(() -> new IllegalArgumentException("Employee not found."));
        if (target.getId().equals(hod.getId())) {
            throw new org.springframework.security.access.AccessDeniedException("You cannot approve your own rating.");
        }
        enforceDepartmentScope(hod, target);
        if (!CompetencyScore.MOD_PENDING.equalsIgnoreCase(cs.getModerationStatus())) {
            return cs;
        }
        cs.setModerationStatus(CompetencyScore.MOD_RELEASED);
        cs.setModeratedBy(hod.getEmpId());
        cs.setModeratedAt(LocalDateTime.now());
        cs.setModerationNote("Approved by HoD");
        scoreRepository.save(cs);
        reportingService.refreshSummary(target.getId());
        audit.record(hod.getEmpId(), "rating_approved", "competency_score", cs.getId().toString(),
                target.getEmpId() + " " + cs.getCompetencyCode() + " " + cs.getMethod() + " " + cs.getScore());
        return cs;
    }

    @Transactional
    public int releaseEmployeeCycle(Long employeeId, String cycle, Employee moderator, String note) {
        Employee target = employeeRepository.findById(employeeId)
                .orElseThrow(() -> new IllegalArgumentException("Employee not found: " + employeeId));
        enforceDepartmentScope(moderator, target);

        List<CompetencyScore> scores = scoreRepository.findByEmployeeId(employeeId);
        LocalDateTime now = LocalDateTime.now();
        String safeNote = note != null ? note.trim() : "";
        int count = 0;
        for (CompetencyScore cs : scores) {
            if ((cycle == null || cycle.isBlank() || cycle.equalsIgnoreCase(cs.getCycle()))
                    && CompetencyScore.MOD_PENDING.equalsIgnoreCase(cs.getModerationStatus())) {
                cs.setModerationStatus(CompetencyScore.MOD_RELEASED);
                cs.setModeratedBy(moderator.getEmpId());
                cs.setModeratedAt(now);
                cs.setModerationNote(safeNote);
                count++;
            }
        }
        scoreRepository.saveAll(scores);
        reportingService.refreshSummary(target.getId());
        audit.record(moderator.getEmpId(), "moderation_released", "employee", target.getEmpId(),
                "Released " + count + " moderated score(s); cycle=" + (cycle == null ? "ALL" : cycle));
        return count;
    }

    public Set<String> resolveAllowedDepartments(Employee viewer) {
        if (accessService.hasAny(viewer.getId(), "scoring.manual", "test.manage", "framework.manage", "access.manage")) {
            return null; // org-wide moderation permission
        }
        Set<String> depts = new LinkedHashSet<>();
        if (viewer.getDepartment() != null && !viewer.getDepartment().isBlank()) {
            depts.add(viewer.getDepartment().trim());
        }
        for (EmployeeRole er : employeeRoles.findByEmployeeId(viewer.getId())) {
            if ("DEPARTMENT".equalsIgnoreCase(er.getScopeType())
                    && er.getScopeValue() != null && !er.getScopeValue().isBlank()
                    && accessService.can(viewer.getId(), "department.view", "DEPARTMENT", er.getScopeValue())) {
                depts.add(er.getScopeValue().trim());
            }
        }
        return depts;
    }

    private void enforceDepartmentScope(Employee viewer, Employee target) {
        Set<String> allowed = resolveAllowedDepartments(viewer);
        if (allowed == null) return;
        String dept = target.getDepartment() != null ? target.getDepartment().trim() : "";
        if (dept.isEmpty() || allowed.stream().noneMatch(d -> d.equalsIgnoreCase(dept))) {
            throw new AccessDeniedException("You may only moderate scores inside your authorized department.");
        }
    }
}
