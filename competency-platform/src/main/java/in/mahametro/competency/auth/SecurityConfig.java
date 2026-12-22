package in.mahametro.competency.auth;

import in.mahametro.competency.access.AccessService;
import in.mahametro.competency.core.AuditService;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.EmployeeRepository;
import jakarta.servlet.http.HttpServletResponse;
import java.net.URI;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.AuthenticationEventPublisher;
import org.springframework.security.authentication.DefaultAuthenticationEventPublisher;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.security.web.authentication.SavedRequestAwareAuthenticationSuccessHandler;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.security.web.header.writers.StaticHeadersWriter;
import org.springframework.security.web.savedrequest.HttpSessionRequestCache;
import org.springframework.security.web.savedrequest.SavedRequest;
import org.springframework.security.web.session.HttpSessionEventPublisher;

/** Login with employee ID and password, or single sign-on header. */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    private final SsoAuthenticationFilter ssoAuthenticationFilter;
    private final LoginRateLimitFilter loginRateLimitFilter;
    private final MustChangePasswordFilter mustChangePasswordFilter;
    private final AuditService auditService;
    private final EmployeeRepository employeeRepository;
    private final AccessService accessService;

    public SecurityConfig(SsoAuthenticationFilter ssoAuthenticationFilter,
                          LoginRateLimitFilter loginRateLimitFilter,
                          MustChangePasswordFilter mustChangePasswordFilter,
                          AuditService auditService,
                          EmployeeRepository employeeRepository,
                          AccessService accessService) {
        this.ssoAuthenticationFilter = ssoAuthenticationFilter;
        this.loginRateLimitFilter = loginRateLimitFilter;
        this.mustChangePasswordFilter = mustChangePasswordFilter;
        this.auditService = auditService;
        this.employeeRepository = employeeRepository;
        this.accessService = accessService;
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
            .headers(headers -> headers
                .contentSecurityPolicy(csp -> csp
                    .policyDirectives("default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; font-src 'self'; media-src 'self' blob:; connect-src 'self'; frame-ancestors 'self'"))
                .frameOptions(frame -> frame.sameOrigin())
                .referrerPolicy(ref -> ref.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.STRICT_ORIGIN_WHEN_CROSS_ORIGIN))
                .httpStrictTransportSecurity(hsts -> hsts.maxAgeInSeconds(31536000).includeSubDomains(true))
                .addHeaderWriter(new StaticHeadersWriter(
                        "Permissions-Policy",
                        "camera=(self), microphone=(self), geolocation=(), payment=(), usb=()")))
            .addFilterBefore(loginRateLimitFilter, UsernamePasswordAuthenticationFilter.class)
            .addFilterBefore(ssoAuthenticationFilter, UsernamePasswordAuthenticationFilter.class)
            .addFilterAfter(mustChangePasswordFilter, AnonymousAuthenticationFilter.class)
            .authorizeHttpRequests(auth -> auth
                .requestMatchers("/login", "/access-requests/**", "/verify", "/verify/**", "/css/**", "/js/**", "/images/**", "/videos/**", "/favicon.ico", "/actuator/health/**").permitAll()
                .requestMatchers("/actuator/**").hasRole("SUPERADMIN")
                .anyRequest().authenticated())
            .exceptionHandling(ex -> ex
                .accessDeniedHandler((request, response, denied) -> {
                    String actor = request.getUserPrincipal() != null ? request.getUserPrincipal().getName() : "ANONYMOUS";
                    String ip = request.getRemoteAddr() != null ? request.getRemoteAddr() : "unknown";
                    auditService.record(actor, "access_denied", "http",
                            request.getMethod() + " " + request.getRequestURI(),
                            "ip=" + ip + "; " + denied.getMessage());
                    response.sendError(HttpServletResponse.SC_FORBIDDEN, "Access Denied");
                }))
            .formLogin(form -> form
                .loginPage("/login")
                .successHandler(roleSafeSuccessHandler())
                .permitAll())
            .logout(logout -> logout
                .logoutSuccessUrl("/login?logout")
                .permitAll())
            // one active session per employee: a new login ends the older one
            .sessionManagement(session -> session.maximumSessions(1));
        return http.build();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    /**
     * Prevents newly signed-in users from being bounced to a privileged SavedRequest (like /admin/employees)
     * that would immediately trigger a 403 error; clears unauthorized saved requests and lands cleanly on /.
     */
    @Bean
    public AuthenticationSuccessHandler roleSafeSuccessHandler() {
        SavedRequestAwareAuthenticationSuccessHandler delegate = new SavedRequestAwareAuthenticationSuccessHandler();
        delegate.setDefaultTargetUrl("/");
        HttpSessionRequestCache cache = new HttpSessionRequestCache();
        return (request, response, authentication) -> {
            SavedRequest saved = cache.getRequest(request, response);
            if (saved != null && authentication != null) {
                Employee emp = employeeRepository.findByEmpId(authentication.getName()).orElse(null);
                String path = "";
                try {
                    path = URI.create(saved.getRedirectUrl()).getPath();
                } catch (IllegalArgumentException ignored) {
                }
                if (emp != null && path != null && !canLandOnSavedPath(emp, path)) {
                    cache.removeRequest(request, response);
                    response.sendRedirect("/");
                    return;
                }
            }
            delegate.onAuthenticationSuccess(request, response, authentication);
        };
    }

    private boolean canLandOnSavedPath(Employee emp, String path) {
        Long id = emp.getId();
        if (path.startsWith("/admin/employees") || path.startsWith("/admin/requests") || path.startsWith("/admin/designations")) {
            return accessService.hasAny(id, "access.manage", "employee.manage");
        }
        if (path.startsWith("/admin/tests")) {
            return accessService.hasAny(id, "test.manage", "access.manage");
        }
        if (path.startsWith("/admin/framework/approvals")) {
            return accessService.hasAny(id, "role_profile.approve", "framework.manage", "access.manage");
        }
        if (path.startsWith("/admin/framework") || path.startsWith("/admin/interventions")) {
            return accessService.hasAny(id, "framework.manage", "test.manage", "access.manage");
        }
        if (path.startsWith("/admin/audit")) {
            return accessService.hasAny(id, "audit.view", "access.manage");
        }
        if (path.startsWith("/admin")) {
            return accessService.hasAny(id, "access.manage", "test.manage");
        }
        if (path.startsWith("/proctor")) {
            return accessService.hasAny(id, "test.proctor", "test.manage", "access.manage");
        }
        if (path.startsWith("/moderation")) {
            return accessService.hasAny(id, "score.moderate", "access.manage");
        }
        if (path.startsWith("/scoring")) {
            return accessService.hasAny(id, "scoring.manual", "test.manage", "access.manage");
        }
        if (path.startsWith("/cell")) {
            return accessService.hasAny(id, "question.manage", "access.manage");
        }
        if (path.startsWith("/questions")) {
            return accessService.hasAny(id, "question.write", "question.approve", "question.manage", "access.manage");
        }
        if (path.startsWith("/plans/training") || path.matches("/plans/\\d+.*") || path.startsWith("/practice/start")) {
            // Personal deep links (one person's training page or plan) may have been saved by whoever used this
            // browser before; land on Home instead of a "not found" page.
            return false;
        }
        if (path.startsWith("/dashboards/org")) {
            return accessService.hasAny(id, "org.view");
        }
        if (path.startsWith("/dashboards/department")) {
            return accessService.hasAny(id, "department.view", "org.view");
        }
        if (path.startsWith("/team")) {
            return accessService.hasAny(id, "team.view", "team.rate", "access.manage");
        }
        if (path.startsWith("/results")) {
            return accessService.hasAny(id, "team.view", "department.view", "org.view", "test.manage", "access.manage");
        }
        if (path.startsWith("/actuator")) {
            return emp.isSystemAdmin();
        }
        if (path.startsWith("/practice") || path.startsWith("/delivery")) {
            return emp.isAssessee() && !emp.isSystemAdmin();
        }
        return true;
    }

    /** Publishes login success and failure events, which the account lockout listens to. */
    @Bean
    public AuthenticationEventPublisher authenticationEventPublisher(ApplicationEventPublisher publisher) {
        return new DefaultAuthenticationEventPublisher(publisher);
    }

    /** Lets Spring Security notice when a session ends, which the one-session rule needs. */
    @Bean
    public HttpSessionEventPublisher httpSessionEventPublisher() {
        return new HttpSessionEventPublisher();
    }
}
