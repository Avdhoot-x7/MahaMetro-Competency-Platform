package in.mahametro.competency.employees;

import in.mahametro.competency.access.AccessService;
import in.mahametro.competency.access.CurrentUser;
import in.mahametro.competency.access.EmployeeRole;
import in.mahametro.competency.access.EmployeeRoleRepository;
import in.mahametro.competency.auth.PasswordPolicy;
import in.mahametro.competency.core.AuditService;
import in.mahametro.competency.reporting.ProfileSummary;
import in.mahametro.competency.reporting.ProfileSummaryRepository;
import in.mahametro.competency.reporting.ReportingService;
import java.security.Principal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

/**
 * Super admin organisation view: every department floats in a dark "space"; opening one shows its people in
 * four tiers (executives, HoDs, supervisors, employees). The super admin can add a department, and add a person
 * to any tier with just an ID and a password (other details optional). Tiers come from roles:
 * management = executive, hod = HoD, supervisor role or anyone with reports = supervisor, everyone else = employee.
 */
@Controller
@RequestMapping("/admin/org-space")
public class OrgSpaceController {

    private static final String[] PERMS = {"access.manage", "org.manage"};
    static final List<String> TIERS = List.of("executive", "hod", "supervisor", "employee");

    private final CurrentUser currentUser;
    private final AccessService access;
    private final EmployeeRepository employees;
    private final EmployeeRoleRepository roles;
    private final ProfileSummaryRepository summaries;
    private final ReportingService reporting;
    private final PasswordEncoder passwordEncoder;
    private final JdbcTemplate jdbc;
    private final AuditService audit;

    public OrgSpaceController(CurrentUser currentUser, AccessService access, EmployeeRepository employees,
                              EmployeeRoleRepository roles, ProfileSummaryRepository summaries, ReportingService reporting,
                              PasswordEncoder passwordEncoder, JdbcTemplate jdbc, AuditService audit) {
        this.currentUser = currentUser;
        this.access = access;
        this.employees = employees;
        this.roles = roles;
        this.summaries = summaries;
        this.reporting = reporting;
        this.passwordEncoder = passwordEncoder;
        this.jdbc = jdbc;
        this.audit = audit;
    }

    @GetMapping
    public String page(Principal principal, Model model) {
        currentUser.requireAny(principal, PERMS);
        model.addAttribute("activeTab", "orgspace");
        return "admin/org_space";
    }

    /** Every department with head counts per tier (departments added but still empty are included). */
    @GetMapping("/api/departments")
    @ResponseBody
    @Transactional(readOnly = true)
    public List<Map<String, Object>> departments(Principal principal) {
        currentUser.requireAny(principal, PERMS);
        Map<String, Map<String, Integer>> counts = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        try {
            for (String d : jdbc.queryForList("SELECT name FROM department", String.class)) counts.put(d, newCounts());
        } catch (RuntimeException ignored) {
            // department table not there yet
        }
        Map<Long, String> tiers = tierMap();
        Map<Long, String> readiness = new HashMap<>();
        summaries.findAll().forEach(s -> { if (s.getReadiness() != null) readiness.put(s.getEmployeeId(), s.getReadiness()); });
        Map<String, int[]> rag = new HashMap<>();
        for (Employee e : employees.findByActiveTrue()) {
            String d = dept(e);
            counts.computeIfAbsent(d, k -> newCounts()).merge(tiers.getOrDefault(e.getId(), "employee"), 1, Integer::sum);
            String r = readiness.getOrDefault(e.getId(), "");
            int[] c = rag.computeIfAbsent(d.toLowerCase(Locale.ROOT), k -> new int[3]);
            if (r.equalsIgnoreCase("Green")) c[0]++; else if (r.equalsIgnoreCase("Amber")) c[1]++; else if (r.equalsIgnoreCase("Red")) c[2]++;
        }
        List<Map<String, Object>> out = new ArrayList<>();
        counts.forEach((d, c) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", d);
            m.putAll(c);
            m.put("total", c.values().stream().mapToInt(Integer::intValue).sum());
            int[] r = rag.getOrDefault(d.toLowerCase(Locale.ROOT), new int[3]);
            m.put("green", r[0]);
            m.put("amber", r[1]);
            m.put("red", r[2]);
            out.add(m);
        });
        return out;
    }

    /** People of one department, in tiers, with readiness. */
    @GetMapping("/api/department")
    @ResponseBody
    @Transactional(readOnly = true)
    public Map<String, Object> department(@RequestParam String name, Principal principal) {
        currentUser.requireAny(principal, PERMS);
        List<Employee> people = employees.findByActiveTrue().stream()
                .filter(e -> dept(e).equalsIgnoreCase(name.trim())).toList();
        Map<Long, String> tiers = tierMap();
        Map<Long, ProfileSummary> sum = new HashMap<>();
        summaries.findAllById(people.stream().map(Employee::getId).toList()).forEach(s -> sum.put(s.getEmployeeId(), s));
        Map<String, List<Map<String, Object>>> byTier = new LinkedHashMap<>();
        TIERS.forEach(t -> byTier.put(t, new ArrayList<>()));
        people.stream().sorted(Comparator.comparing(Employee::getNameEn, String.CASE_INSENSITIVE_ORDER)).forEach(e -> {
            Map<String, Object> p = new LinkedHashMap<>();
            p.put("id", e.getId());
            p.put("empId", e.getEmpId());
            p.put("name", e.getNameEn());
            p.put("designation", e.getDesignation());
            p.put("reportsTo", e.getReportingOfficer());
            ProfileSummary s = sum.get(e.getId());
            p.put("readiness", s != null ? s.getReadiness() : null);
            byTier.get(tiers.getOrDefault(e.getId(), "employee")).add(p);
        });
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("name", name.trim());
        out.put("tiers", byTier);
        return out;
    }

    public record NewDepartment(String name) {}

    @PostMapping("/api/department")
    @ResponseBody
    @Transactional
    public ResponseEntity<Map<String, Object>> addDepartment(@RequestBody NewDepartment body, Principal principal) {
        Employee me = currentUser.requireAny(principal, PERMS);
        String name = body.name() == null ? "" : body.name().trim();
        if (name.length() < 2 || name.length() > 120) {
            return ResponseEntity.badRequest().body(Map.of("error", "Give the department a name (2 to 120 characters)."));
        }
        Integer exists = jdbc.queryForObject("SELECT COUNT(*) FROM department WHERE LOWER(name) = LOWER(?)", Integer.class, name);
        boolean used = employees.findByActiveTrue().stream().anyMatch(e -> dept(e).equalsIgnoreCase(name));
        if ((exists != null && exists > 0) || used) {
            return ResponseEntity.badRequest().body(Map.of("error", "That department already exists."));
        }
        jdbc.update("INSERT INTO department (name, created_by, created_at) VALUES (?, ?, ?)", name, me.getEmpId(), LocalDateTime.now());
        audit.record(me.getEmpId(), "department_added", "department", name, "added from organisation view");
        return ResponseEntity.ok(Map.of("ok", true, "name", name));
    }

    /** ID prefixes by level: executive EX-001, HoD H-001, supervisor S-001, employee EMP-001 (continues the existing EMP- series). */
    static String prefixFor(String tier) {
        return switch (tier == null ? "" : tier) {
            case "executive" -> "EX-";
            case "hod" -> "H-";
            case "supervisor" -> "S-";
            default -> "EMP-";
        };
    }

    /** The next free ID for a level, e.g. H-014. The person adding can still change it. */
    @GetMapping("/api/next-id")
    @ResponseBody
    public Map<String, Object> nextId(@RequestParam(defaultValue = "employee") String tier, Principal principal) {
        currentUser.requireAny(principal, "access.manage", "org.manage");
        String prefix = prefixFor(tier);
        int max = 0;
        for (String id : jdbc.queryForList("SELECT emp_id FROM employee WHERE emp_id LIKE ?", String.class, prefix + "%")) {
            String rest = id.substring(prefix.length());
            if (rest.matches("\\d{1,9}")) max = Math.max(max, Integer.parseInt(rest));
        }
        String next;
        do {
            max++;
            next = prefix + String.format("%03d", max);
        } while (employees.findByEmpId(next).isPresent());
        return Map.of("id", next, "pattern", prefix + "###");
    }

    public record NewPerson(String department, String tier, String empId, String password, String name, String designation,
                            String email, String mobile, String reportsTo, String roleFamilyCode) {}

    /** Adds a person to a department tier. Only ID and password are required; they must change the password on first login. */
    @PostMapping("/api/person")
    @ResponseBody
    @Transactional
    public ResponseEntity<Map<String, Object>> addPerson(@RequestBody NewPerson p, Principal principal) {
        Employee me = currentUser.requireAny(principal, PERMS);
        String empId = p.empId() == null ? "" : p.empId().trim().toUpperCase(Locale.ROOT);
        if (!empId.matches("[A-Z0-9][A-Z0-9._-]{1,39}")) {
            return ResponseEntity.badRequest().body(Map.of("error", "ID: 2-40 letters, numbers, dot, dash or underscore."));
        }
        if (employees.findByEmpId(empId).isPresent()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Someone already has the ID " + empId + "."));
        }
        String pwError = PasswordPolicy.validate(p.password());
        if (pwError != null) {
            return ResponseEntity.badRequest().body(Map.of("error", pwError));
        }
        String tier = TIERS.contains(p.tier()) ? p.tier() : "employee";
        String dept = p.department() == null ? "" : p.department().trim();
        if (dept.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Choose a department."));
        }
        String reportsTo = p.reportsTo() == null ? "" : p.reportsTo().trim().toUpperCase(Locale.ROOT);
        if (!reportsTo.isEmpty() && employees.findByEmpId(reportsTo).isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Reports-to ID " + reportsTo + " was not found."));
        }

        Employee e = new Employee(empId, blank(p.name()) ? empId : p.name().trim());
        e.setDepartment(dept);
        e.setDesignation(blank(p.designation()) ? defaultDesignation(tier) : p.designation().trim());
        if (!blank(p.email())) e.setEmail(p.email().trim());
        if (!blank(p.mobile())) e.setMobile(p.mobile().trim());
        if (!blank(p.roleFamilyCode())) e.setRoleFamilyCode(p.roleFamilyCode().trim().toUpperCase(Locale.ROOT));
        e.setReportingOfficer(reportsTo);
        e.setPasswordHash(passwordEncoder.encode(p.password()));
        e.setMustChangePassword(true);
        e.setSource("org_space");
        boolean governance = "executive".equals(tier);
        e.setAccountCategory(governance ? Employee.CAT_GOVERNANCE_STAFF : Employee.CAT_OPERATIONAL_STAFF);
        e.setAssessee(!governance);
        e = employees.save(e);

        switch (tier) {
            case "executive" -> roles.save(new EmployeeRole(e.getId(), "management", EmployeeRole.SCOPE_ALL, "", me.getEmpId()));
            case "hod" -> roles.save(new EmployeeRole(e.getId(), "hod", "DEPARTMENT", dept, me.getEmpId()));
            case "supervisor" -> roles.save(new EmployeeRole(e.getId(), "supervisor", EmployeeRole.SCOPE_ALL, "", me.getEmpId()));
            default -> { }
        }
        reporting.refreshSummary(e.getId());
        audit.record(me.getEmpId(), "employee_created", "employee", empId, "org view: " + tier + " in " + dept);
        return ResponseEntity.ok(Map.of("ok", true, "empId", empId));
    }

    /** employee id -> tier, from roles and reporting lines. */
    private Map<Long, String> tierMap() {
        Map<Long, String> m = new HashMap<>();
        Map<Long, Set<String>> byEmp = roles.findAll().stream().collect(Collectors.groupingBy(EmployeeRole::getEmployeeId,
                Collectors.mapping(EmployeeRole::getRoleCode, Collectors.toSet())));
        Set<String> managers = Set.copyOf(employees.findDistinctReportingOfficers());
        for (Employee e : employees.findByActiveTrue()) {
            Set<String> r = byEmp.getOrDefault(e.getId(), Set.of());
            String t = r.contains("management") ? "executive"
                    : r.contains("hod") ? "hod"
                    : (r.contains("supervisor") || managers.contains(e.getEmpId())) ? "supervisor" : "employee";
            m.put(e.getId(), t);
        }
        return m;
    }

    private static Map<String, Integer> newCounts() {
        Map<String, Integer> c = new LinkedHashMap<>();
        TIERS.forEach(t -> c.put(t, 0));
        return c;
    }

    private static String dept(Employee e) {
        return e.getDepartment() == null || e.getDepartment().isBlank() ? "No department" : e.getDepartment().trim();
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static String defaultDesignation(String tier) {
        return switch (tier) {
            case "executive" -> "Executive";
            case "hod" -> "Head of Department";
            case "supervisor" -> "Supervisor";
            default -> "Employee";
        };
    }
}
