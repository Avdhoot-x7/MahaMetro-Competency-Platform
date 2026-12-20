package in.mahametro.competency.auth;

import in.mahametro.competency.core.RateLimiterService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Locale;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Bounded per-IP and per-account rate limit filter on POST /login authentication attempts.
 */
@Component
public class LoginRateLimitFilter extends OncePerRequestFilter {

    private final RateLimiterService rateLimiter;

    public LoginRateLimitFilter(RateLimiterService rateLimiter) {
        this.rateLimiter = rateLimiter;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        if ("POST".equalsIgnoreCase(request.getMethod())) {
            String uri = request.getRequestURI();
            String ctx = request.getContextPath();
            String path = (ctx != null && !ctx.isEmpty() && uri.startsWith(ctx)) ? uri.substring(ctx.length()) : uri;
            if ("/login".equals(path)) {
                String ip = request.getRemoteAddr() != null ? request.getRemoteAddr() : "unknown";
                String username = request.getParameter("username");
                String userKey = (username == null || username.isBlank()) ? "anon" : username.trim().toUpperCase(Locale.ROOT);
                boolean ipOk = rateLimiter.allow("login-ip:" + ip, 40, 900L);
                boolean userOk = rateLimiter.allow("login-user:" + userKey, 15, 900L);
                if (!ipOk || !userOk) {
                    response.setStatus(429);
                    response.sendRedirect(response.encodeRedirectURL(ctx + "/login?rateLimited=true"));
                    return;
                }
            }
        }
        filterChain.doFilter(request, response);
    }
}
