package in.mahametro.competency.profile;

import in.mahametro.competency.employees.EmployeeRepository;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.security.Principal;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Counts successful visits to result, answer-review and development plan pages for the profile score. */
@Configuration
public class ActivityInterceptor implements WebMvcConfigurer, HandlerInterceptor {

    private final ActivityService activity;
    private final EmployeeRepository employees;

    public ActivityInterceptor(ActivityService activity, EmployeeRepository employees) {
        this.activity = activity;
        this.employees = employees;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns("/delivery/attempts/*/summary", "/delivery/attempts/*/review",
                "/results/me", "/plans", "/plans/*", "/idp-resources/*/file");
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception ex) {
        if (ex != null || !"GET".equals(request.getMethod()) || response.getStatus() >= 400) return;
        Principal p = request.getUserPrincipal();
        if (p == null) return;
        String uri = request.getRequestURI();
        String kind = uri.endsWith("/review") ? "review_view"
                : (uri.contains("/plans") || uri.contains("/idp-resources/")) ? "idp_view" : "result_view";
        employees.findByEmpId(p.getName()).ifPresent(e -> activity.bump(e.getId(), kind));
    }
}
