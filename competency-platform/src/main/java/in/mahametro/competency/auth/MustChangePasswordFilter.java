package in.mahametro.competency.auth;

import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.EmployeeRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Forces authenticated employees whose must_change_password flag is true to rotate their temporary password
 * before accessing any functional route.
 */
@Component
public class MustChangePasswordFilter extends OncePerRequestFilter {

    private final EmployeeRepository employees;

    public MustChangePasswordFilter(EmployeeRepository employees) {
        this.employees = employees;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.isAuthenticated() && !(auth instanceof AnonymousAuthenticationToken)) {
            String uri = request.getRequestURI();
            String ctx = request.getContextPath();
            String path = (ctx != null && !ctx.isEmpty() && uri.startsWith(ctx)) ? uri.substring(ctx.length()) : uri;

            if (!isAllowedDuringPasswordRotation(path)) {
                Employee emp = employees.findByEmpId(auth.getName()).orElse(null);
                if (emp != null && emp.isMustChangePassword()) {
                    response.sendRedirect(response.encodeRedirectURL(ctx + "/profile?forcePasswordChange=1"));
                    return;
                }
            }
        }
        filterChain.doFilter(request, response);
    }

    private boolean isAllowedDuringPasswordRotation(String path) {
        return "/profile".equals(path)
                || "/profile/change-password".equals(path)
                || "/logout".equals(path)
                || "/error".equals(path)
                || "/favicon.ico".equals(path)
                || path.startsWith("/css/")
                || path.startsWith("/js/")
                || path.startsWith("/actuator/health");
    }
}
