package in.mahametro.competency.reporting;

import in.mahametro.competency.access.AccessService;
import in.mahametro.competency.development.DevelopmentPlanItem;
import in.mahametro.competency.development.DevelopmentPlanItemRepository;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.EmployeeRepository;
import in.mahametro.competency.employees.GradeRepository;
import in.mahametro.competency.employees.RoleFamilyRepository;
import in.mahametro.competency.scoring.CompetencyScore;
import in.mahametro.competency.scoring.CompetencyScoreRepository;
import in.mahametro.competency.scoring.Profile;
import in.mahametro.competency.scoring.ProfileRow;
import in.mahametro.competency.scoring.ProfileService;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Service managing stored profile summaries, high-performance dashboards,
 * server-side paging, and Excel reports.
 */
@Service
public class ReportingService {

    private final ProfileSummaryRepository summaries;
    private final EmployeeRepository employees;
    private final ProfileService profileService;
    private final AccessService access;
    private final RoleFamilyRepository roleFamilies;
    private final GradeRepository grades;
    private final CompetencyScoreRepository competencyScores;
    private final DevelopmentPlanItemRepository planItems;

    public ReportingService(ProfileSummaryRepository summaries, EmployeeRepository employees,
            ProfileService profileService, AccessService access, RoleFamilyRepository roleFamilies,
            GradeRepository grades, CompetencyScoreRepository competencyScores,
            DevelopmentPlanItemRepository planItems) {
        this.summaries = summaries;
        this.employees = employees;
        this.profileService = profileService;
        this.access = access;
        this.roleFamilies = roleFamilies;
        this.grades = grades;
        this.competencyScores = competencyScores;
        this.planItems = planItems;
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(ReportingService.class);
    private ScoreSnapshotService snapshotService;
    private in.mahametro.competency.tests.TestOutcomeService testOutcomes;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setTestOutcomes(in.mahametro.competency.tests.TestOutcomeService testOutcomes) {
        this.testOutcomes = testOutcomes;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setSnapshotService(ScoreSnapshotService snapshotService) {
        this.snapshotService = snapshotService;
    }

    /**
     * Refreshes the stored profile summary for a single employee.
     */
    @Transactional
    public ProfileSummary refreshSummary(Long employeeId) {
        Optional<Employee> empOpt = employees.findById(employeeId);
        if (empOpt.isEmpty() || !empOpt.get().isAssessee() || empOpt.get().isSystemAdmin()
                || empOpt.get().getRoleFamilyCode() == null || empOpt.get().getRoleFamilyCode().isBlank()) {
            summaries.findById(employeeId).ifPresent(summaries::delete);
            return null;
        }

        Employee emp = empOpt.get();
        Profile profile = profileService.build(emp);

        ProfileSummary summary = summaries.findById(employeeId)
                .orElseGet(() -> new ProfileSummary(emp.getId(), "Not assessed", null, 0, 0, 0));

        applyProfileToSummary(summary, profile,
                competencyScores.existsByEmployeeIdAndModerationStatus(emp.getId(), CompetencyScore.MOD_PENDING));
        applyTestOutcome(summary, emp);

        ProfileSummary saved = summaries.saveAndFlush(summary);
        if (snapshotService != null) {
            snapshotService.captureEmployee(saved.getEmployeeId()); // keep this month's trend point current
        }
        return saved;
    }

    /**
     * Rebuilds profile summaries for all employees with role families.
     */
    @Transactional
    public int refreshAllSummaries() {
        List<Employee> active = employees.findByActiveTrueAndAssesseeTrue().stream()
                .filter(e -> e.isAssessee() && !e.isSystemAdmin()
                        && e.getRoleFamilyCode() != null && !e.getRoleFamilyCode().isBlank())
                .collect(Collectors.toList());

        if (active.isEmpty()) {
            return 0;
        }

        Map<Long, Profile> profileMap = profileService.buildAll(active);
        List<ProfileSummary> batch = new ArrayList<>();

        for (Employee e : active) {
            Profile p = profileMap.get(e.getId());
            if (p != null) {
                ProfileSummary s = summaries.findById(e.getId())
                        .orElseGet(() -> new ProfileSummary(e.getId(), "Not assessed", null, 0, 0, 0));
                boolean hasPendingMod = competencyScores.existsByEmployeeIdAndModerationStatus(
                        e.getId(), CompetencyScore.MOD_PENDING);
                applyProfileToSummary(s, p, hasPendingMod);
                applyTestOutcome(s, e);
                batch.add(s);
            }
        }
        summaries.saveAll(batch);
        return batch.size();
    }

    /**
     * Folds required-test pass/fail into the profile colour: a missed or failed required test makes it Red;
     * passing every required test makes an unassessed profile Green.
     */
    private void applyTestOutcome(ProfileSummary s, Employee e) {
        if (testOutcomes == null) return;
        try {
            in.mahametro.competency.tests.TestOutcomeService.Outcome o = testOutcomes.outcome(e);
            s.setTestOutcome(o.overall());
            if (in.mahametro.competency.tests.TestOutcomeService.FAIL.equals(o.overall())) {
                s.setReadiness("Red");
            } else if (in.mahametro.competency.tests.TestOutcomeService.PASS.equals(o.overall())
                    && "Not assessed".equalsIgnoreCase(s.getReadiness())) {
                s.setReadiness("Green");
            }
        } catch (RuntimeException ex) {
            log.warn("Test outcome skipped for employee {}: {}", e.getId(), ex.getMessage());
        }
    }

    private void applyProfileToSummary(ProfileSummary s, Profile p, boolean hasPendingModeration) {
        s.setReadiness(p.getReadiness());
        s.setIndexPct(p.getIndex());
        s.setAssessedCount(p.getAssessed());
        s.setGapsCount(p.getGaps());
        s.setSafetyGates(p.getSafetyGates());
        if (p.getSafetyGates() > 0) {
            s.setSafetyDutyBlocked(true);
            if (s.getSafetyGateOpenedAt() == null) {
                s.setSafetyGateOpenedAt(LocalDateTime.now());
            }
        }
        s.setModerationStatus(hasPendingModeration ? CompetencyScore.MOD_PENDING : CompetencyScore.MOD_RELEASED);
    }

    /**
     * Returns paged staff results filtered by user scope and optional filter criteria.
     */
    @Transactional(readOnly = true)
    public Page<StaffSummaryRow> getPagedStaffResults(Employee viewer, StaffFilter filter, Pageable pageable) {
        List<StaffSummaryRow> allVisible = getFilteredSummaryRows(viewer, filter);

        int start = (int) pageable.getOffset();
        if (start >= allVisible.size()) {
            return new PageImpl<>(Collections.emptyList(), pageable, allVisible.size());
        }
        int end = Math.min(start + pageable.getPageSize(), allVisible.size());
        List<StaffSummaryRow> paged = allVisible.subList(start, end);

        return new PageImpl<>(paged, pageable, allVisible.size());
    }

    /**
     * Returns headline readiness breakdown (Red, Amber, Green, Total) for the visible audience.
     */
    @Transactional(readOnly = true)
    public Map<String, Integer> getHeadlineCounts(Employee viewer, StaffFilter filter) {
        StaffFilter baseFilter = new StaffFilter();
        baseFilter.setDepartment(filter.getDepartment());
        baseFilter.setRoleFamilyCode(filter.getRoleFamilyCode());
        baseFilter.setQ(filter.getQ());

        List<StaffSummaryRow> rows = getFilteredSummaryRows(viewer, baseFilter);
        int red = 0, amber = 0, green = 0, notAssessed = 0;
        for (StaffSummaryRow r : rows) {
            if ("Red".equalsIgnoreCase(r.getReadiness())) red++;
            else if ("Amber".equalsIgnoreCase(r.getReadiness())) amber++;
            else if ("Green".equalsIgnoreCase(r.getReadiness())) green++;
            else notAssessed++;
        }
        Map<String, Integer> map = new HashMap<>();
        map.put("red", red);
        map.put("amber", amber);
        map.put("green", green);
        map.put("notAssessed", notAssessed);
        map.put("total", rows.size());
        return map;
    }

    /**
     * Dashboard for a supervisor showing direct reports, team readiness, and top gaps.
     */
    @Transactional(readOnly = true)
    public DashboardSummary getSupervisorDashboard(Employee supervisor) {
        List<Employee> members = employees.findByReportingOfficerAndActiveTrueAndAssesseeTrue(supervisor.getEmpId())
                .stream().filter(e -> e.isAssessee() && !e.isSystemAdmin()).collect(Collectors.toList());
        return buildDashboardForEmployees(members);
    }

    /**
     * Dashboard for an HoD showing departmental workforce readiness and role family breakdown.
     */
    @Transactional(readOnly = true)
    public DashboardSummary getDepartmentDashboard(String department) {
        List<Employee> deptMembers = findDepartmentAssessees(department);
        DashboardSummary summary = buildDashboardForEmployees(deptMembers);

        // Breakdown by Role Family
        Map<String, List<Employee>> byFamily = deptMembers.stream()
                .collect(Collectors.groupingBy(e -> e.getRoleFamilyCode() != null ? e.getRoleFamilyCode() : "–"));

        List<DashboardSummary.BreakdownRow> breakdowns = new ArrayList<>();
        Map<Long, ProfileSummary> sumMap = summaries.findByEmployeeIdIn(
                deptMembers.stream().map(Employee::getId).collect(Collectors.toSet()))
                .stream().collect(Collectors.toMap(ProfileSummary::getEmployeeId, s -> s));

        for (Map.Entry<String, List<Employee>> entry : byFamily.entrySet()) {
            String code = entry.getKey();
            List<Employee> grp = entry.getValue();
            int red = 0, amber = 0, green = 0, assessed = 0;
            double totalIdx = 0;
            int idxCount = 0;
            for (Employee e : grp) {
                ProfileSummary s = sumMap.get(e.getId());
                if (s != null) {
                    if ("Red".equalsIgnoreCase(s.getReadiness())) red++;
                    else if ("Amber".equalsIgnoreCase(s.getReadiness())) amber++;
                    else if ("Green".equalsIgnoreCase(s.getReadiness())) green++;
                    if (!"Not assessed".equalsIgnoreCase(s.getReadiness())) assessed++;
                    if (s.getIndexPct() != null) {
                        totalIdx += s.getIndexPct();
                        idxCount++;
                    }
                }
            }
            Double avgIdx = idxCount > 0 ? Math.round(10.0 * totalIdx / idxCount) / 10.0 : null;
            breakdowns.add(new DashboardSummary.BreakdownRow(code, code, grp.size(), assessed, red, amber, green, avgIdx));
        }
        breakdowns.sort(Comparator.comparing(DashboardSummary.BreakdownRow::getKey));
        summary.setBreakdowns(breakdowns);
        populateSteeringKpis(summary);
        return summary;
    }

    /**
     * Executive organisation-wide dashboard for Management and Assessment Cell.
     */
    @Transactional(readOnly = true)
    public DashboardSummary getOrgDashboard() {
        List<Employee> allStaff = employees.findByActiveTrueAndAssesseeTrue().stream()
                .filter(e -> e.isAssessee() && !e.isSystemAdmin() && e.getRoleFamilyCode() != null)
                .collect(Collectors.toList());
        DashboardSummary summary = buildDashboardForEmployees(allStaff);

        // Breakdown by Department
        Map<String, List<Employee>> byDept = allStaff.stream()
                .collect(Collectors.groupingBy(e -> e.getDepartment() != null && !e.getDepartment().isBlank() ? e.getDepartment() : "General"));

        List<DashboardSummary.BreakdownRow> breakdowns = new ArrayList<>();
        Map<Long, ProfileSummary> sumMap = summaries.findByEmployeeIdIn(
                allStaff.stream().map(Employee::getId).collect(Collectors.toSet()))
                .stream().collect(Collectors.toMap(ProfileSummary::getEmployeeId, s -> s));

        for (Map.Entry<String, List<Employee>> entry : byDept.entrySet()) {
            String deptName = entry.getKey();
            List<Employee> grp = entry.getValue();
            int red = 0, amber = 0, green = 0, assessed = 0;
            double totalIdx = 0;
            int idxCount = 0;
            for (Employee e : grp) {
                ProfileSummary s = sumMap.get(e.getId());
                if (s != null) {
                    if ("Red".equalsIgnoreCase(s.getReadiness())) red++;
                    else if ("Amber".equalsIgnoreCase(s.getReadiness())) amber++;
                    else if ("Green".equalsIgnoreCase(s.getReadiness())) green++;
                    if (!"Not assessed".equalsIgnoreCase(s.getReadiness())) assessed++;
                    if (s.getIndexPct() != null) {
                        totalIdx += s.getIndexPct();
                        idxCount++;
                    }
                }
            }
            Double avgIdx = idxCount > 0 ? Math.round(10.0 * totalIdx / idxCount) / 10.0 : null;
            breakdowns.add(new DashboardSummary.BreakdownRow(deptName, deptName, grp.size(), assessed, red, amber, green, avgIdx));
        }
        breakdowns.sort(Comparator.comparing(DashboardSummary.BreakdownRow::getKey));
        summary.setBreakdowns(breakdowns);
        populateSteeringKpis(summary);
        return summary;
    }

    private void populateSteeringKpis(DashboardSummary summary) {
        List<DevelopmentPlanItem> allPlanItems = planItems.findAll();
        long totalGapItems = allPlanItems.stream()
                .filter(i -> !"strength".equalsIgnoreCase(i.getGapType()))
                .count();
        long closedGapItems = allPlanItems.stream()
                .filter(i -> !"strength".equalsIgnoreCase(i.getGapType()) && "done".equalsIgnoreCase(i.getStatus()))
                .count();
        summary.setGapClosureRatePct(totalGapItems == 0 ? 0.0 : Math.round(1000.0 * closedGapItems / totalGapItems) / 10.0);
        summary.setAssessorConsistencyPct(computeAssessorConsistencyPct());
    }

    private Double computeAssessorConsistencyPct() {
        List<CompetencyScore> allScores = competencyScores.findAll();
        Map<String, List<CompetencyScore>> byKey = new HashMap<>();
        for (CompetencyScore cs : allScores) {
            byKey.computeIfAbsent(cs.getEmployeeId() + "|" + cs.getCompetencyCode() + "|" + cs.getCycle(),
                    k -> new ArrayList<>()).add(cs);
        }
        int paired = 0;
        int consistent = 0;
        for (List<CompetencyScore> group : byKey.values()) {
            CompetencyScore rating = null;
            CompetencyScore obj = null;
            for (CompetencyScore cs : group) {
                if ("rating".equalsIgnoreCase(cs.getMethod())) rating = cs;
                else if ("knowledge".equalsIgnoreCase(cs.getMethod()) || "sjt".equalsIgnoreCase(cs.getMethod())) obj = cs;
            }
            if (rating != null && obj != null) {
                paired++;
                int rLvl = rating.getRatingLevel() != null
                        ? rating.getRatingLevel()
                        : profileService.scoreToLevel(rating.getScore().doubleValue());
                int oLvl = profileService.scoreToLevel(obj.getScore().doubleValue());
                if (Math.abs(rLvl - oLvl) <= 1) {
                    consistent++;
                }
            }
        }
        return paired == 0 ? null : Math.round(1000.0 * consistent / paired) / 10.0;
    }

    /**
     * Generates downloadable Excel (.xlsx) report of staff assessment results.
     */
    @Transactional(readOnly = true)
    public byte[] exportStaffResults(Employee viewer, StaffFilter filter) throws IOException {
        List<StaffSummaryRow> rows = getFilteredSummaryRows(viewer, filter);

        try (Workbook wb = new XSSFWorkbook()) {
            Sheet sheet = wb.createSheet("Staff Results");

            String[] cols = {
                "Employee ID", "Name (English)", "Name (Marathi)", "Department", "Location",
                "Designation", "Role Family", "Grade", "Reporting Officer",
                "Readiness", "Competency Met %", "Total Gaps", "Safety Gates"
            };

            Row headerRow = sheet.createRow(0);
            CellStyle headerStyle = wb.createCellStyle();
            Font font = wb.createFont();
            font.setBold(true);
            font.setColor(IndexedColors.WHITE.getIndex());
            headerStyle.setFont(font);
            headerStyle.setFillForegroundColor(IndexedColors.DARK_BLUE.getIndex());
            headerStyle.setFillPattern(FillPatternType.SOLID_FOREGROUND);

            for (int i = 0; i < cols.length; i++) {
                Cell cell = headerRow.createCell(i);
                cell.setCellValue(cols[i]);
                cell.setCellStyle(headerStyle);
                sheet.setColumnWidth(i, 20 * 256);
            }
            sheet.createFreezePane(0, 1);

            int rowIdx = 1;
            for (StaffSummaryRow r : rows) {
                Row row = sheet.createRow(rowIdx++);
                row.createCell(0).setCellValue(sanitizeSpreadsheetCell(r.getEmpId()));
                row.createCell(1).setCellValue(sanitizeSpreadsheetCell(r.getNameEn()));
                row.createCell(2).setCellValue(sanitizeSpreadsheetCell(r.getNameMr() != null ? r.getNameMr() : ""));
                row.createCell(3).setCellValue(sanitizeSpreadsheetCell(r.getDepartment() != null ? r.getDepartment() : ""));
                row.createCell(4).setCellValue(sanitizeSpreadsheetCell(r.getLocation() != null ? r.getLocation() : ""));
                row.createCell(5).setCellValue(sanitizeSpreadsheetCell(r.getDesignation() != null ? r.getDesignation() : ""));
                row.createCell(6).setCellValue(sanitizeSpreadsheetCell(r.getRoleFamilyCode() != null ? r.getRoleFamilyCode() : ""));
                row.createCell(7).setCellValue(sanitizeSpreadsheetCell(r.getGradeCode() != null ? r.getGradeCode() : ""));
                row.createCell(8).setCellValue(sanitizeSpreadsheetCell(r.getReportingOfficer() != null ? r.getReportingOfficer() : ""));
                row.createCell(9).setCellValue(sanitizeSpreadsheetCell(r.getReadiness() != null ? r.getReadiness() : "Not assessed"));
                if (r.getIndexPct() != null) {
                    row.createCell(10).setCellValue(r.getIndexPct());
                } else {
                    row.createCell(10).setCellValue("-");
                }
                row.createCell(11).setCellValue(r.getGapsCount());
                row.createCell(12).setCellValue(r.getSafetyGates());
            }

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            wb.write(out);
            return out.toByteArray();
        }
    }

    public static String sanitizeSpreadsheetCell(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        char first = value.charAt(0);
        if (first == '=' || first == '+' || first == '-' || first == '@' || first == '\t' || first == '\r') {
            return "'" + value;
        }
        return value;
    }

    private List<Employee> findDepartmentAssessees(String department) {
        if (department == null || department.isBlank()) {
            return Collections.emptyList();
        }
        if ("General".equalsIgnoreCase(department.trim())) {
            return employees.findByActiveTrueAndAssesseeTrue().stream()
                    .filter(e -> e.isAssessee() && !e.isSystemAdmin()
                            && (e.getDepartment() == null || e.getDepartment().isBlank() || "General".equalsIgnoreCase(e.getDepartment())))
                    .collect(Collectors.toList());
        }
        return employees.findByDepartmentAndActiveTrueAndAssesseeTrue(department.trim()).stream()
                .filter(e -> e.isAssessee() && !e.isSystemAdmin())
                .collect(Collectors.toList());
    }

    private List<StaffSummaryRow> getFilteredSummaryRows(Employee viewer, StaffFilter filter) {
        List<Employee> base;
        if (access.hasAny(viewer.getId(), "org.view", "test.manage", "access.manage")) {
            base = employees.findByActiveTrueAndAssesseeTrue();
        } else if (access.hasAny(viewer.getId(), "department.view")) {
            base = employees.findByActiveTrueAndAssesseeTrue().stream()
                    .filter(e -> (viewer.getDepartment() != null && !viewer.getDepartment().isBlank()
                            && viewer.getDepartment().equalsIgnoreCase(e.getDepartment()))
                            || (e.getDepartment() != null && !e.getDepartment().isBlank()
                            && access.can(viewer.getId(), "department.view", "DEPARTMENT", e.getDepartment())))
                    .collect(Collectors.toList());
        } else if (access.hasAny(viewer.getId(), "team.view")) {
            base = employees.findByReportingOfficerAndActiveTrueAndAssesseeTrue(viewer.getEmpId());
        } else {
            base = Collections.singletonList(viewer);
        }

        // Apply filters (strictly exclude SYSTEM_ADMIN and non-assessee governance accounts from analytics)
        String q = filter.getQ().toLowerCase(Locale.ROOT);
        String dept = filter.getDepartment();
        String rf = filter.getRoleFamilyCode();
        String gr = filter.getGradeCode();
        String ro = filter.getReportingOfficer();

        List<Employee> filtered = base.stream()
                .filter(e -> e.isAssessee() && !e.isSystemAdmin())
                .filter(e -> q.isEmpty() || e.getEmpId().toLowerCase(Locale.ROOT).contains(q)
                        || e.getNameEn().toLowerCase(Locale.ROOT).contains(q)
                        || e.getDesignation().toLowerCase(Locale.ROOT).contains(q))
                .filter(e -> dept.isEmpty() || dept.equalsIgnoreCase(e.getDepartment()))
                .filter(e -> rf.isEmpty() || rf.equalsIgnoreCase(e.getRoleFamilyCode()))
                .filter(e -> gr.isEmpty() || gr.equalsIgnoreCase(e.getGradeCode()))
                .filter(e -> ro.isEmpty() || ro.equalsIgnoreCase(e.getReportingOfficer()))
                .sorted(Comparator.comparing(Employee::getEmpId))
                .collect(Collectors.toList());

        Map<Long, ProfileSummary> sumMap = summaries.findByEmployeeIdIn(
                filtered.stream().map(Employee::getId).collect(Collectors.toSet()))
                .stream().collect(Collectors.toMap(ProfileSummary::getEmployeeId, s -> s));

        String readinessFilter = filter.getReadiness();
        List<StaffSummaryRow> rows = new ArrayList<>();
        for (Employee e : filtered) {
            ProfileSummary s = sumMap.get(e.getId());
            StaffSummaryRow row = new StaffSummaryRow(e, s);
            if (readinessFilter.isEmpty() || readinessFilter.equalsIgnoreCase(row.getReadiness())) {
                rows.add(row);
            }
        }
        applySorting(rows, filter.getSort());
        return rows;
    }

    @Transactional(readOnly = true)
    public List<StaffSummaryRow> getSupervisorStaffRows(Employee supervisor, StaffFilter filter) {
        List<Employee> members = employees.findByReportingOfficerAndActiveTrueAndAssesseeTrue(supervisor.getEmpId());

        String q = filter != null && filter.getQ() != null ? filter.getQ().toLowerCase(Locale.ROOT) : "";
        String readinessFilter = filter != null && filter.getReadiness() != null ? filter.getReadiness() : "";
        String sort = filter != null && filter.getSort() != null && !filter.getSort().isEmpty() ? filter.getSort() : "score_desc";

        List<Employee> filtered = members.stream()
                .filter(e -> e.isAssessee() && !e.isSystemAdmin())
                .filter(e -> q.isEmpty() || e.getEmpId().toLowerCase(Locale.ROOT).contains(q)
                        || e.getNameEn().toLowerCase(Locale.ROOT).contains(q)
                        || (e.getDesignation() != null && e.getDesignation().toLowerCase(Locale.ROOT).contains(q)))
                .collect(Collectors.toList());

        Map<Long, ProfileSummary> sumMap = summaries.findByEmployeeIdIn(
                filtered.stream().map(Employee::getId).collect(Collectors.toSet()))
                .stream().collect(Collectors.toMap(ProfileSummary::getEmployeeId, s -> s));

        List<StaffSummaryRow> rows = new ArrayList<>();
        for (Employee e : filtered) {
            ProfileSummary s = sumMap.get(e.getId());
            StaffSummaryRow row = new StaffSummaryRow(e, s);
            if (readinessFilter.isEmpty() || readinessFilter.equalsIgnoreCase(row.getReadiness())) {
                rows.add(row);
            }
        }

        applySorting(rows, sort);
        return rows;
    }

    @Transactional(readOnly = true)
    public List<StaffSummaryRow> getDepartmentStaffRows(String department, StaffFilter filter) {
        List<Employee> deptMembers = findDepartmentAssessees(department);

        String q = filter != null && filter.getQ() != null ? filter.getQ().toLowerCase(Locale.ROOT) : "";
        String rf = filter != null && filter.getRoleFamilyCode() != null ? filter.getRoleFamilyCode() : "";
        String readinessFilter = filter != null && filter.getReadiness() != null ? filter.getReadiness() : "";
        String sort = filter != null && filter.getSort() != null && !filter.getSort().isEmpty() ? filter.getSort() : "score_desc";

        List<Employee> filtered = deptMembers.stream()
                .filter(e -> e.isAssessee() && !e.isSystemAdmin())
                .filter(e -> q.isEmpty() || e.getEmpId().toLowerCase(Locale.ROOT).contains(q)
                        || e.getNameEn().toLowerCase(Locale.ROOT).contains(q)
                        || (e.getDesignation() != null && e.getDesignation().toLowerCase(Locale.ROOT).contains(q)))
                .filter(e -> rf.isEmpty() || rf.equalsIgnoreCase(e.getRoleFamilyCode()))
                .collect(Collectors.toList());

        Map<Long, ProfileSummary> sumMap = summaries.findByEmployeeIdIn(
                filtered.stream().map(Employee::getId).collect(Collectors.toSet()))
                .stream().collect(Collectors.toMap(ProfileSummary::getEmployeeId, s -> s));

        List<StaffSummaryRow> rows = new ArrayList<>();
        for (Employee e : filtered) {
            ProfileSummary s = sumMap.get(e.getId());
            StaffSummaryRow row = new StaffSummaryRow(e, s);
            if (readinessFilter.isEmpty() || readinessFilter.equalsIgnoreCase(row.getReadiness())) {
                rows.add(row);
            }
        }

        applySorting(rows, sort);
        return rows;
    }

    private void applySorting(List<StaffSummaryRow> rows, String sort) {
        if ("score_desc".equalsIgnoreCase(sort)) {
            rows.sort((a, b) -> {
                Double sa = a.getIndexPct();
                Double sb = b.getIndexPct();
                if (sa == null && sb == null) return 0;
                if (sa == null) return 1;
                if (sb == null) return -1;
                return Double.compare(sb, sa);
            });
        } else if ("score_asc".equalsIgnoreCase(sort)) {
            rows.sort((a, b) -> {
                Double sa = a.getIndexPct();
                Double sb = b.getIndexPct();
                if (sa == null && sb == null) return 0;
                if (sa == null) return 1;
                if (sb == null) return -1;
                return Double.compare(sa, sb);
            });
        } else if ("gaps_desc".equalsIgnoreCase(sort)) {
            rows.sort(Comparator.comparingInt(StaffSummaryRow::getGapsCount).reversed());
        } else if ("name_asc".equalsIgnoreCase(sort)) {
            rows.sort(Comparator.comparing(StaffSummaryRow::getNameEn, String.CASE_INSENSITIVE_ORDER));
        } else if ("name_desc".equalsIgnoreCase(sort)) {
            rows.sort(Comparator.comparing(StaffSummaryRow::getNameEn, String.CASE_INSENSITIVE_ORDER).reversed());
        } else {
            rows.sort(Comparator.comparing(StaffSummaryRow::getEmpId));
        }
    }

    public DashboardSummary buildDashboardForEmployees(List<Employee> emps) {
        DashboardSummary sum = new DashboardSummary();
        sum.setTotalPeople(emps.size());

        if (emps.isEmpty()) {
            return sum;
        }

        Map<Long, ProfileSummary> sumMap = summaries.findByEmployeeIdIn(
                emps.stream().map(Employee::getId).collect(Collectors.toSet()))
                .stream().collect(Collectors.toMap(ProfileSummary::getEmployeeId, s -> s));

        int red = 0, amber = 0, green = 0, notAssessed = 0, assessed = 0, gates = 0, blockedCount = 0, over30Days = 0;
        double indexSum = 0;
        int indexCount = 0;
        LocalDateTime cutoff30 = LocalDateTime.now().minusDays(30);

        for (Employee e : emps) {
            ProfileSummary s = sumMap.get(e.getId());
            if (s != null) {
                if ("Red".equalsIgnoreCase(s.getReadiness())) red++;
                else if ("Amber".equalsIgnoreCase(s.getReadiness())) amber++;
                else if ("Green".equalsIgnoreCase(s.getReadiness())) green++;
                else notAssessed++;

                if (!"Not assessed".equalsIgnoreCase(s.getReadiness())) {
                    assessed++;
                }
                gates += s.getSafetyGates();
                if (s.isSafetyDutyBlocked() || s.getSafetyGates() > 0) {
                    blockedCount++;
                    if (s.getSafetyGateOpenedAt() != null && s.getSafetyGateOpenedAt().isBefore(cutoff30)) {
                        over30Days++;
                    }
                }
                if (s.getIndexPct() != null) {
                    indexSum += s.getIndexPct();
                    indexCount++;
                }
            } else {
                notAssessed++;
            }
        }

        sum.setAssessedPeople(assessed);
        sum.setCoveragePct(emps.isEmpty() ? 0.0 : Math.round(1000.0 * assessed / emps.size()) / 10.0);
        sum.setRedCount(red);
        sum.setAmberCount(amber);
        sum.setGreenCount(green);
        sum.setNotAssessedCount(notAssessed);
        sum.setSafetyGates(gates);
        sum.setBlockedSafetyDutyCount(blockedCount);
        sum.setOpenSafetyGatesOver30Days(over30Days);
        sum.setRedSharePct(emps.isEmpty() ? 0.0 : Math.round(1000.0 * red / emps.size()) / 10.0);
        sum.setGreenSharePct(emps.isEmpty() ? 0.0 : Math.round(1000.0 * green / emps.size()) / 10.0);
        sum.setAverageIndexPct(indexCount > 0 ? Math.round(10.0 * indexSum / indexCount) / 10.0 : null);

        // Top Gaps
        Map<String, Integer> gapCounts = new HashMap<>();
        Map<String, ProfileRow> metaMap = new HashMap<>();
        Map<Long, Profile> profileMap = profileService.buildAll(emps);

        for (Profile p : profileMap.values()) {
            for (ProfileRow r : p.getRows()) {
                if (r.isAssessed() && r.getGap() > 0) {
                    gapCounts.put(r.getCode(), gapCounts.getOrDefault(r.getCode(), 0) + 1);
                    metaMap.putIfAbsent(r.getCode(), r);
                }
            }
        }

        List<DashboardSummary.TopGapDTO> top = gapCounts.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                .limit(5)
                .map(entry -> {
                    ProfileRow r = metaMap.get(entry.getKey());
                    return new DashboardSummary.TopGapDTO(entry.getKey(), r.getName(), r.getCategory(), r.isSafetyCritical(), entry.getValue());
                })
                .collect(Collectors.toList());


        sum.setTopGaps(top);
        return sum;
    }
}
