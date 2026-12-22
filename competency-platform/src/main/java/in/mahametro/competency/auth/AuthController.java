package in.mahametro.competency.auth;

import in.mahametro.competency.access.AccessRequest;
import in.mahametro.competency.access.AccessRequestRepository;
import in.mahametro.competency.access.AccessService;
import in.mahametro.competency.access.EmployeeRoleRepository;
import in.mahametro.competency.core.AuditLogRepository;
import in.mahametro.competency.delivery.Attempt;
import in.mahametro.competency.delivery.AttemptRepository;
import in.mahametro.competency.delivery.PracticeController;
import in.mahametro.competency.development.DevelopmentPlanItem;
import in.mahametro.competency.development.Intervention;
import in.mahametro.competency.development.InterventionRepository;
import in.mahametro.competency.development.PrescriptionService;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.EmployeeRepository;
import in.mahametro.competency.questions.Question;
import in.mahametro.competency.questions.QuestionRepository;
import in.mahametro.competency.questions.ResourceLibraryService;
import in.mahametro.competency.questions.SectionLock;
import in.mahametro.competency.questions.SectionLockService;
import in.mahametro.competency.questions.WeaknessLoopService;
import in.mahametro.competency.reporting.DashboardSummary;
import in.mahametro.competency.reporting.ProfileSummaryRepository;
import in.mahametro.competency.reporting.ReportingService;
import in.mahametro.competency.reporting.StaffFilter;
import in.mahametro.competency.reporting.StaffSummaryRow;
import in.mahametro.competency.scoring.ProfileService;
import in.mahametro.competency.tests.AssessmentTest;
import in.mahametro.competency.tests.AssessmentTestRepository;
import in.mahametro.competency.tests.TestService;
import java.security.Principal;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.ResponseBody;

/**
 * Controller for login and role-first landing workspace dispatch.
 * Routes System Admins, Executives/Assessment Cell, Proctors, SMEs, HODs,
 * Supervisors, and Operational Candidates into dedicated, uncluttered workspaces.
 */
@Controller
public class AuthController {

    @RequestMapping(value = "/favicon.ico", method = {RequestMethod.GET, RequestMethod.HEAD})
    @ResponseBody
    public ResponseEntity<Void> favicon() {
        return ResponseEntity.noContent().build();
    }

    public static class TestStatusInfo {
        private final String statusType; // "COMPLETED", "IN_PROGRESS", "NOT_ATTEMPTED"
        private final String displayBadge;
        private final boolean notAttempted;
        private final Long attemptId;
        private final String dateStr;

        public TestStatusInfo(String statusType, String displayBadge, boolean notAttempted, Long attemptId, String dateStr) {
            this.statusType = statusType;
            this.displayBadge = displayBadge;
            this.notAttempted = notAttempted;
            this.attemptId = attemptId;
            this.dateStr = dateStr;
        }

        public String getStatusType() { return statusType; }
        public String getDisplayBadge() { return displayBadge; }
        public boolean isNotAttempted() { return notAttempted; }
        public Long getAttemptId() { return attemptId; }
        public String getDateStr() { return dateStr; }
    }

    private final EmployeeRepository employees;
    private final AccessService accessService;
    private final AccessRequestRepository accessRequestRepository;
    private final AuditLogRepository auditLogRepository;
    private final ProfileSummaryRepository profileSummaries;
    private final ProfileService profileService;
    private final TestService testService;
    private final AssessmentTestRepository testRepository;
    private final PrescriptionService prescriptionService;
    private final InterventionRepository interventionRepository;
    private final AttemptRepository attemptRepository;
    private final QuestionRepository questionRepository;
    private final EmployeeRoleRepository employeeRoleRepository;
    private final SectionLockService sectionLockService;
    private final ResourceLibraryService resourceLibraryService;
    private final WeaknessLoopService weaknessLoopService;
    private final PracticeController practiceController;
    private final ReportingService reportingService;
    private in.mahametro.competency.reporting.ScoreSnapshotService snapshotService;
    private in.mahametro.competency.reporting.MyTeamService myTeamService;
    private in.mahametro.competency.tests.CandidateTestsService candidateTests;
    private in.mahametro.competency.tests.TestOutcomeService testOutcomes;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setCandidateTests(in.mahametro.competency.tests.CandidateTestsService candidateTests,
                                  in.mahametro.competency.tests.TestOutcomeService testOutcomes) {
        this.candidateTests = candidateTests;
        this.testOutcomes = testOutcomes;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setMyTeamService(in.mahametro.competency.reporting.MyTeamService myTeamService) {
        this.myTeamService = myTeamService;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setSnapshotService(in.mahametro.competency.reporting.ScoreSnapshotService snapshotService) {
        this.snapshotService = snapshotService;
    }

    /** Charts and plain-language highlights shared by the supervisor, HoD and executive homes. */
    private void addLeadershipCharts(Model model, String groupName, in.mahametro.competency.reporting.DashboardSummary s,
                                     java.util.List<in.mahametro.competency.reporting.ScoreSnapshotService.MonthPoint> months,
                                     java.util.List<StaffSummaryRow> lowestFirst) {
        var trend = in.mahametro.competency.reporting.ChartModels.trend(months);
        model.addAttribute("chartStatus", in.mahametro.competency.reporting.ChartModels.statusBar(
                s.getRedCount(), s.getAmberCount(), s.getGreenCount(), s.getNotAssessedCount()));
        model.addAttribute("chartTrend", trend);
        model.addAttribute("chartGaps", in.mahametro.competency.reporting.ChartModels.gapBars(s.getTopGaps()));
        model.addAttribute("chartBreakdown", in.mahametro.competency.reporting.ChartModels.breakdownBars(s.getBreakdowns()));
        model.addAttribute("highlights", in.mahametro.competency.reporting.ChartModels.highlights(groupName, s, trend, lowestFirst));
    }
    private final boolean demoDataEnabled;
    private final org.springframework.core.env.Environment environment;

    public AuthController(EmployeeRepository employees,
                          AccessService accessService,
                          AccessRequestRepository accessRequestRepository,
                          AuditLogRepository auditLogRepository,
                          ProfileSummaryRepository profileSummaries,
                          ProfileService profileService,
                          TestService testService,
                          AssessmentTestRepository testRepository,
                          PrescriptionService prescriptionService,
                          InterventionRepository interventionRepository,
                          AttemptRepository attemptRepository,
                          QuestionRepository questionRepository,
                          EmployeeRoleRepository employeeRoleRepository,
                          SectionLockService sectionLockService,
                          ResourceLibraryService resourceLibraryService,
                          WeaknessLoopService weaknessLoopService,
                          PracticeController practiceController,
                          ReportingService reportingService,
                          @Value("${app.demo-data:false}") boolean demoDataEnabled,
                          org.springframework.core.env.Environment environment) {
        this.environment = environment;
        this.employees = employees;
        this.accessService = accessService;
        this.accessRequestRepository = accessRequestRepository;
        this.auditLogRepository = auditLogRepository;
        this.profileSummaries = profileSummaries;
        this.profileService = profileService;
        this.testService = testService;
        this.testRepository = testRepository;
        this.prescriptionService = prescriptionService;
        this.interventionRepository = interventionRepository;
        this.attemptRepository = attemptRepository;
        this.questionRepository = questionRepository;
        this.employeeRoleRepository = employeeRoleRepository;
        this.sectionLockService = sectionLockService;
        this.resourceLibraryService = resourceLibraryService;
        this.weaknessLoopService = weaknessLoopService;
        this.practiceController = practiceController;
        this.reportingService = reportingService;
        this.demoDataEnabled = demoDataEnabled;
    }

    private in.mahametro.competency.development.LeaderWorkService leaderWork;
    private in.mahametro.competency.development.InsightsService insights;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setInsights(in.mahametro.competency.development.InsightsService insights) {
        this.insights = insights;
    }

    /** JSON for the interactive dashboard; "{}"-safe when the service is missing or fails. */
    private String insightJson(java.util.function.Supplier<String> s) {
        if (insights == null) return null;
        try {
            return s.get();
        } catch (RuntimeException ex) {
            return null;
        }
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setLeaderWork(in.mahametro.competency.development.LeaderWorkService leaderWork) {
        this.leaderWork = leaderWork;
    }

    /** Bot lines and (for a supervisor) the team watch rows. */
    @SuppressWarnings("unchecked")
    private void addLeaderWork(Employee me, Model model, boolean withTeam, boolean approver, String deptFilter) {
        if (leaderWork == null) {
            model.addAttribute("botTasks", List.of());
            return;
        }
        List<in.mahametro.competency.development.LeaderWorkService.MemberWatch> team =
                withTeam ? leaderWork.team(me) : List.of();
        List<in.mahametro.competency.development.LeaderWorkService.RaterGroup> approvals =
                approver ? leaderWork.approvals(me, deptFilter) : null;
        int waiting = model.getAttribute("pendingOfficialCount") instanceof Integer n ? n : 0;
        java.time.LocalDateTime testsDue = null;
        Object cards = model.getAttribute("testCards");
        if (cards instanceof List<?> list) {
            for (Object o : list) {
                if (o instanceof in.mahametro.competency.tests.CandidateTestsService.TestCard c
                        && c.isTodo() && c.deadlineMillis() != null) {
                    java.time.LocalDateTime d = java.time.LocalDateTime.ofInstant(
                            java.time.Instant.ofEpochMilli(c.deadlineMillis()), java.time.ZoneId.systemDefault());
                    if (testsDue == null || d.isBefore(testsDue)) testsDue = d;
                }
            }
        }
        int[] myTraining = me.isAssessee() ? leaderWork.training(me) : null;
        model.addAttribute("teamWatch", team);
        model.addAttribute("behindGoal", team.stream().filter(
                in.mahametro.competency.development.LeaderWorkService.MemberWatch::behindGoal).toList());
        model.addAttribute("teamTestsGiven", team.stream().mapToInt(
                in.mahametro.competency.development.LeaderWorkService.MemberWatch::testsGiven).sum());
        model.addAttribute("teamTestsAvailable", team.stream().mapToInt(
                in.mahametro.competency.development.LeaderWorkService.MemberWatch::testsAvailable).sum());
        model.addAttribute("toRateCount", team.stream().filter(
                in.mahametro.competency.development.LeaderWorkService.MemberWatch::needsRating).count());
        model.addAttribute("approvalCount", approvals == null ? 0
                : approvals.stream().mapToInt(g -> g.items().size()).sum());
        model.addAttribute("botTasks", leaderWork.botTasks(me.isAssessee(), waiting, testsDue, team, approvals, myTraining));
    }

    private in.mahametro.competency.employees.DepartmentDirectory departmentDirectory;
    private in.mahametro.competency.access.OtpService otpService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setRegistrationSupport(in.mahametro.competency.employees.DepartmentDirectory departmentDirectory,
                                       in.mahametro.competency.access.OtpService otpService) {
        this.departmentDirectory = departmentDirectory;
        this.otpService = otpService;
    }

    @GetMapping("/login")
    public String login(Model model) {
        // Quick-fill demo buttons only on a developer PC, never under the production profile.
        model.addAttribute("demoDataEnabled", demoDataEnabled && !environment.matchesProfiles("prod"));
        model.addAttribute("departments", departmentDirectory == null ? List.of() : departmentDirectory.names());
        model.addAttribute("emailOtp", otpService != null && otpService.emailReady());
        model.addAttribute("smsOtp", otpService != null && otpService.smsReady());
        return "login";
    }

    @GetMapping("/")
    public String home(Principal principal, Model model) {
        if (principal == null) {
            return "redirect:/login";
        }
        Employee me = employees.findByEmpId(principal.getName()).orElse(null);
        if (me == null) {
            return "redirect:/login";
        }
        model.addAttribute("employee", me);

        boolean isSysAdmin = accessService.hasAny(me.getId(), "access.manage");
        boolean isCell = accessService.hasAny(me.getId(), "test.manage", "framework.manage");
        boolean isOrgExec = accessService.hasAny(me.getId(), "org.view");
        boolean isHod = accessService.hasAny(me.getId(), "department.view");
        boolean isSupervisor = accessService.hasAny(me.getId(), "team.view");
        boolean isProctor = accessService.hasAny(me.getId(), "test.proctor");
        boolean isSme = accessService.hasAny(me.getId(), "question.approve");
        boolean isProgrammer = accessService.hasAny(me.getId(), "question.write");

        // 1. System Administrator -> Pure Governance & Database Administration Workspace (no courses/tests)
        if (isSysAdmin && !me.isAssessee()) {
            model.addAttribute("totalStaff", employees.count());
            model.addAttribute("assesseeCount", employees.countByActiveTrueAndAssesseeTrue());
            model.addAttribute("inactiveOrLocked", employees.countInactiveOrLocked());
            model.addAttribute("pendingRequests", accessRequestRepository.countByStatus(AccessRequest.STATUS_PENDING));
            // Global executives (the "spaceship" on admin home) and departments (its planets)
            List<Employee> globalExecs = employeeRoleRepository.findByRoleCode("global_executive").stream()
                    .map(r -> employees.findById(r.getEmployeeId()).orElse(null))
                    .filter(java.util.Objects::nonNull).distinct()
                    .sorted(java.util.Comparator.comparing(Employee::getNameEn, String.CASE_INSENSITIVE_ORDER)).toList();
            model.addAttribute("globalExecs", globalExecs);
            model.addAttribute("planetDepts", employees.findDistinctAssesseeDepartments().stream()
                    .filter(d -> d != null && !d.isBlank()).limit(6).toList());
            model.addAttribute("flaggedAttempts", attemptRepository.countByStatus(Attempt.STATUS_FLAGGED));
            model.addAttribute("inProgressAttempts", attemptRepository.countByStatus(Attempt.STATUS_IN_PROGRESS));
            model.addAttribute("approvedQuestions", questionRepository.countByStatus(Question.APPROVED));
            model.addAttribute("submittedQuestions", questionRepository.countByStatus(Question.SUBMITTED));
            model.addAttribute("publishedTests", testRepository.countByStatus(AssessmentTest.STATUS_PUBLISHED));
            model.addAttribute("recentAuditLogs", auditLogRepository.findTop15ByOrderByAtDesc());
            model.addAttribute("pendingReqList", accessRequestRepository.findByStatusOrderByCreatedAtDesc(AccessRequest.STATUS_PENDING)
                    .stream().limit(5).toList());
            return "workspace/admin_home";
        }

        // 2A. Global Executive: every department's dashboards; their team is all HoDs. More than one may exist.
        boolean isGlobalExec = employeeRoleRepository.findByEmployeeId(me.getId()).stream()
                .anyMatch(r -> "global_executive".equalsIgnoreCase(r.getRoleCode()));
        if (isGlobalExec && !me.isAssessee()) {
            in.mahametro.competency.reporting.DashboardSummary orgSummary = reportingService.getOrgDashboard();
            model.addAttribute("orgSummary", orgSummary);
            model.addAttribute("insightJson", insightJson(() -> insights.organisation()));
            model.addAttribute("hods", insights == null ? List.of() : insights.hods());
            model.addAttribute("highlights", in.mahametro.competency.reporting.ChartModels.highlights("the organisation", orgSummary,
                    in.mahametro.competency.reporting.ChartModels.trend(
                            snapshotService == null ? List.of() : snapshotService.trendForOrganisation(12)), List.of()));
            return "workspace/global_home";
        }

        // 2. Non-Assessee Corporate Executive or Assessment Cell Officer
        if ((isOrgExec || isCell) && !me.isAssessee()) {
            in.mahametro.competency.reporting.DashboardSummary orgSummary = reportingService.getOrgDashboard();
            model.addAttribute("orgSummary", orgSummary);
            model.addAttribute("isCell", isCell);
            model.addAttribute("publishedTests", testRepository.countByStatus(AssessmentTest.STATUS_PUBLISHED));
            model.addAttribute("flaggedAttempts", attemptRepository.countByStatus(Attempt.STATUS_FLAGGED));
            model.addAttribute("pendingRequests", accessRequestRepository.countByStatus(AccessRequest.STATUS_PENDING));
            model.addAttribute("submittedQuestions", questionRepository.countByStatus(Question.SUBMITTED));
            model.addAttribute("totalQuestions", questionRepository.count());
            model.addAttribute("approvedQuestions", questionRepository.countByStatus(Question.APPROVED));
            model.addAttribute("nonApprovedQuestions", questionRepository.countByStatusIn(
                    List.of(Question.DRAFT, Question.SUBMITTED, Question.CHANGES_REQUESTED, Question.REJECTED)));
            model.addAttribute("draftQuestions", questionRepository.countByStatus(Question.DRAFT));
            model.addAttribute("changesRequestedQuestions", questionRepository.countByStatus(Question.CHANGES_REQUESTED));
            model.addAttribute("rejectedQuestions", questionRepository.countByStatus(Question.REJECTED));
            model.addAttribute("activeProgrammers", employeeRoleRepository.countDistinctEmployeesByRoleCode("programmer"));
            model.addAttribute("activeSmes", employeeRoleRepository.countDistinctEmployeesByRoleCode("subject_expert"));
            model.addAttribute("activeSectionLocks", sectionLockService.listAllLocks());
            StaffFilter topFilter = new StaffFilter();
            topFilter.setSort("score_asc");
            List<StaffSummaryRow> attention = reportingService.getPagedStaffResults(me, topFilter, PageRequest.of(0, 6)).getContent();
            model.addAttribute("attentionRows", attention);
            addLeadershipCharts(model, "the organisation", orgSummary,
                    snapshotService == null ? List.of() : snapshotService.trendForOrganisation(12), attention);
            model.addAttribute("myTeam", myTeamService == null ? List.of() : myTeamService.directReports(me, true));
            model.addAttribute("insightJson", insightJson(() -> insights.organisation()));
            return "workspace/executive_home";
        }

        // 3. Dedicated Proctor Workspace (location-scoped)
        if (isProctor && !me.isAssessee() && !isOrgExec) {
            Map<Long, Employee> candMap = new HashMap<>();
            Map<Long, AssessmentTest> testMap = new HashMap<>();
            List<Attempt> flagged = attemptRepository.findByStatusOrderBySubmittedAtDesc(Attempt.STATUS_FLAGGED)
                    .stream().filter(a -> {
                        Employee c = candMap.computeIfAbsent(a.getEmployeeId(), k -> employees.findById(k).orElse(null));
                        return isProctorScopedCandidate(me, c);
                    }).toList();
            List<Attempt> active = attemptRepository.findByStatusOrderByStartedAtDesc(Attempt.STATUS_IN_PROGRESS)
                    .stream().filter(a -> {
                        Employee c = candMap.computeIfAbsent(a.getEmployeeId(), k -> employees.findById(k).orElse(null));
                        return isProctorScopedCandidate(me, c);
                    }).toList();
            for (Attempt a : flagged) {
                testMap.computeIfAbsent(a.getTestId(), k -> testRepository.findById(k).orElse(null));
            }
            for (Attempt a : active) {
                testMap.computeIfAbsent(a.getTestId(), k -> testRepository.findById(k).orElse(null));
            }
            model.addAttribute("flaggedList", flagged);
            model.addAttribute("activeList", active);
            model.addAttribute("candMap", candMap);
            model.addAttribute("testMap", testMap);
            model.addAttribute("scoredCount", attemptRepository.countByStatus(Attempt.STATUS_SCORED));
            return "workspace/proctor_home";
        }

        // 4A. Question Author / Programmer Workspace (Status KPI cards + Section Claim + Resources + Weakness Loop)
        if (isProgrammer && !isSme && !me.isAssessee() && !isOrgExec) {
            SectionLock myLock = sectionLockService.getActiveLockForUser(SectionLock.ROLE_PROGRAMMER, me.getEmpId()).orElse(null);
            String myLockKey = myLock != null ? myLock.getSectionKey() : null;
            model.addAttribute("draftCount", questionRepository.countByStatus(Question.DRAFT));
            model.addAttribute("submittedCount", questionRepository.countByStatus(Question.SUBMITTED));
            model.addAttribute("changesRequestedCount", questionRepository.countByStatus(Question.CHANGES_REQUESTED));
            model.addAttribute("approvedCount", questionRepository.countByStatus(Question.APPROVED));
            model.addAttribute("rejectedCount", questionRepository.countByStatus(Question.REJECTED));
            model.addAttribute("myDraftCount", questionRepository.countByAuthorEmpIdAndStatus(me.getEmpId(), Question.DRAFT));
            model.addAttribute("mySubmittedCount", questionRepository.countByAuthorEmpIdAndStatus(me.getEmpId(), Question.SUBMITTED));
            model.addAttribute("myChangesRequestedCount", questionRepository.countByAuthorEmpIdAndStatus(me.getEmpId(), Question.CHANGES_REQUESTED));
            model.addAttribute("myApprovedCount", questionRepository.countByAuthorEmpIdAndStatus(me.getEmpId(), Question.APPROVED));
            model.addAttribute("myLock", myLock);
            model.addAttribute("sectionMap", sectionLockService.getSectionMap());
            model.addAttribute("resourceCount", resourceLibraryService.listAll().size());
            model.addAttribute("weaknessCount", weaknessLoopService.analyseWeaknesses(null, null).size());
            model.addAttribute("recentReturned", questionRepository.findByStatusInOrderByIdDesc(List.of(Question.CHANGES_REQUESTED))
                    .stream()
                    .filter(q -> me.getEmpId().equalsIgnoreCase(q.getAuthorEmpId())
                            || (myLockKey != null && myLockKey.equals(q.getTopicNo())))
                    .limit(6)
                    .toList());
            return "workspace/programmer_home";
        }

        // 4B. Subject Matter Expert / Section Approver Workspace
        if ((isSme || isProgrammer) && !me.isAssessee() && !isOrgExec) {
            List<Question> pending = questionRepository.findByStatus(Question.SUBMITTED).stream().limit(8).toList();
            model.addAttribute("pendingList", pending);
            model.addAttribute("waitingCount", questionRepository.countByStatus(Question.SUBMITTED));
            model.addAttribute("changesRequestedCount", questionRepository.countByStatus(Question.CHANGES_REQUESTED));
            model.addAttribute("draftCount", questionRepository.countByStatus(Question.DRAFT));
            model.addAttribute("nonApprovedCount", questionRepository.countByStatusIn(
                    List.of(Question.DRAFT, Question.SUBMITTED, Question.CHANGES_REQUESTED, Question.REJECTED)));
            model.addAttribute("approvedCount", questionRepository.countByStatus(Question.APPROVED));
            model.addAttribute("rejectedCount", questionRepository.countByStatus(Question.REJECTED));
            model.addAttribute("myReviewLock", sectionLockService.getActiveLockForUser(SectionLock.ROLE_APPROVER, me.getEmpId()).orElse(null));
            model.addAttribute("sectionMap", sectionLockService.getSectionMap());
            model.addAttribute("isSme", isSme);
            model.addAttribute("isProgrammer", isProgrammer);
            return "workspace/sme_home";
        }

        // Load personal assessee data ONLY if employee is an assessee
        if (me.isAssessee()) {
            attachCandidateData(me, model);
        }

        // 5. Level 3: Head of Department Workspace
        if (isHod) {
            String dept = me.getDepartment() != null ? me.getDepartment().trim() : "";
            DashboardSummary deptSummary = reportingService.getDepartmentDashboard(dept);
            StaffFilter fDesc = new StaffFilter();
            fDesc.setSort("score_desc");
            StaffFilter fAsc = new StaffFilter();
            fAsc.setSort("score_asc");
            model.addAttribute("departmentSummary", deptSummary);
            model.addAttribute("topStaff", reportingService.getDepartmentStaffRows(dept, fDesc).stream().limit(5).toList());
            model.addAttribute("lowStaff", reportingService.getDepartmentStaffRows(dept, fAsc).stream().limit(5).toList());
            model.addAttribute("isAssessee", me.isAssessee());
            model.addAttribute("myTeam", myTeamService == null ? List.of() : myTeamService.directReports(me, false));
            addLeaderWork(me, model, false, true, "");
            model.addAttribute("insightJson", insightJson(() -> insights.department(dept)));
            addLeadershipCharts(model, dept.isEmpty() ? "your department" : dept, deptSummary,
                    snapshotService == null ? List.of() : snapshotService.trendForDepartment(dept, 12),
                    reportingService.getDepartmentStaffRows(dept, fAsc).stream().limit(1).toList());
            return "workspace/hod_home";
        }

        // 6. Level 2: Supervisor Workspace
        if (isSupervisor) {
            DashboardSummary supSummary = reportingService.getSupervisorDashboard(me);
            StaffFilter fAsc = new StaffFilter();
            fAsc.setSort("score_asc");
            List<StaffSummaryRow> teamRows = reportingService.getSupervisorStaffRows(me, fAsc);
            model.addAttribute("supervisorSummary", supSummary);
            model.addAttribute("teamRows", teamRows);
            model.addAttribute("isAssessee", me.isAssessee());
            addLeaderWork(me, model, true, false, "");
            model.addAttribute("insightJson", insightJson(() -> insights.team(me)));
            addLeadershipCharts(model, "your team", supSummary,
                    snapshotService == null ? List.of() : snapshotService.trendForReportingOfficer(me.getEmpId(), 12), teamRows);
            return "workspace/supervisor_home";
        }

        // 7. Level 1: Operational Candidate Workspace
        return "workspace/candidate_home";
    }

    private boolean isProctorScopedCandidate(Employee proctor, Employee candidate) {
        if (candidate == null) {
            return false;
        }
        if (accessService.hasAny(proctor.getId(), "access.manage", "test.manage", "org.view")) {
            return true;
        }
        if (accessService.can(proctor.getId(), "test.proctor", "ALL", "")) {
            return true;
        }
        return candidate.getLocation() != null && !candidate.getLocation().isBlank()
                && accessService.can(proctor.getId(), "test.proctor", "LOCATION", candidate.getLocation());
    }

    private void attachCandidateData(Employee me, Model model) {
        profileSummaries.findById(me.getId()).ifPresent(summary -> {
            model.addAttribute("summary", summary);
            model.addAttribute("safetyDutyBlocked", summary.isSafetyDutyBlocked());
            model.addAttribute("moderationStatus", summary.getModerationStatus());
        });
        try {
            model.addAttribute("profile", profileService.build(me));
        } catch (Exception ignored) {
        }

        model.addAttribute("practiceSections", practiceController.getSections());
        model.addAttribute("drillRows", practiceController.drillRows(me));
        model.addAttribute("testCards", candidateTests == null ? List.of() : candidateTests.cards(me));
        if (testOutcomes != null) {
            model.addAttribute("testOutcome", testOutcomes.outcome(me));
        }

        List<AssessmentTest> available = testService.findAvailableTests(me);
        List<AssessmentTest> attemptTests = available.stream()
                .filter(t -> !t.isPractice())
                .collect(Collectors.toList());
        model.addAttribute("attemptTests", attemptTests);

        List<Attempt> candidateAttempts = attemptRepository.findByEmployeeIdOrderByStartedAtDesc(me.getId());
        Map<Long, List<Attempt>> attemptsByTest = candidateAttempts.stream()
                .collect(Collectors.groupingBy(Attempt::getTestId));

        Map<Long, TestStatusInfo> testStatusMap = new HashMap<>();
        int pendingOfficialCount = 0;
        DateTimeFormatter dtf = DateTimeFormatter.ofPattern("yyyy-MM-dd");

        for (AssessmentTest t : attemptTests) {
            List<Attempt> list = attemptsByTest.getOrDefault(t.getId(), Collections.emptyList());
            if (list.isEmpty()) {
                testStatusMap.put(t.getId(), new TestStatusInfo("NOT_ATTEMPTED", "Pending", true, null, ""));
                pendingOfficialCount++;
            } else {
                Attempt latest = list.get(0);
                if (Attempt.STATUS_SCORED.equalsIgnoreCase(latest.getStatus())
                        || Attempt.STATUS_SUBMITTED.equalsIgnoreCase(latest.getStatus())
                        || Attempt.STATUS_FLAGGED.equalsIgnoreCase(latest.getStatus())) {
                    String scoreText = latest.getPercent() != null
                            ? String.format(Locale.US, "%.1f%%", latest.getPercent())
                            : latest.getStatus();
                    String dateText = latest.getSubmittedAt() != null ? latest.getSubmittedAt().format(dtf)
                            : (latest.getStartedAt() != null ? latest.getStartedAt().format(dtf) : "");
                    String badge = Attempt.STATUS_FLAGGED.equalsIgnoreCase(latest.getStatus())
                            ? "Under Verification"
                            : "Completed (" + scoreText + ")";
                    testStatusMap.put(t.getId(), new TestStatusInfo("COMPLETED", badge, false, latest.getId(), dateText));
                } else if (latest.isInProgress()) {
                    testStatusMap.put(t.getId(), new TestStatusInfo("IN_PROGRESS", "In Progress (Resume)", false, latest.getId(), ""));
                    pendingOfficialCount++;
                } else {
                    testStatusMap.put(t.getId(), new TestStatusInfo("NOT_ATTEMPTED", "Pending", true, null, ""));
                    pendingOfficialCount++;
                }
            }
        }
        model.addAttribute("testStatusMap", testStatusMap);
        model.addAttribute("pendingOfficialCount", pendingOfficialCount);

        prescriptionService.getLatestPlan(me.getId()).ifPresent(plan -> {
            model.addAttribute("plan", plan);
            List<DevelopmentPlanItem> items = prescriptionService.getItems(plan.getId());
            model.addAttribute("planItems", items);
            List<Long> ivIds = items.stream()
                    .map(DevelopmentPlanItem::getInterventionId)
                    .filter(Objects::nonNull)
                    .distinct()
                    .toList();
            Map<Long, Intervention> ivMap = interventionRepository.findAllById(ivIds).stream()
                    .collect(Collectors.toMap(Intervention::getId, i -> i));
            model.addAttribute("interventions", ivMap);
        });
    }
}
