package in.mahametro.competency.auth;

import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.EmployeeRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.security.web.util.matcher.IpAddressMatcher;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Single Sign-On (SSO) filter for enterprise reverse-proxy and intranet portal environments.
 * When enabled, extracts the authenticated employee ID from a trusted gateway header
 * (e.g. X-Remote-User, X-Forwarded-User) after verifying the request originates from
 * an authorized proxy IP, bypassing manual password prompts.
 */
@Component
public class SsoAuthenticationFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(SsoAuthenticationFilter.class);

    @Value("${app.sso.header-enabled:false}")
    private boolean headerSsoEnabled;

    @Value("${app.sso.header-name:X-Remote-User}")
    private String ssoHeaderName;

    @Value("${app.sso.trusted-proxies:127.0.0.1,::1}")
    private String trustedProxiesConfig;

    /** Header the single sign-on gateway must send with every request; the value must equal {@link #sharedSecret}. */
    @Value("${app.sso.secret-header-name:X-SSO-Gateway-Secret}")
    private String secretHeaderName;

    /** Shared secret known only to the gateway and this app. With no secret configured, header sign-on is refused. */
    @Value("${app.sso.shared-secret:}")
    private String sharedSecret;

    /** Smallest network allowed in the trusted proxy list: /29 for IPv4 (8 addresses), /125 for IPv6. */
    static final int MIN_IPV4_PREFIX = 29;
    static final int MIN_IPV6_PREFIX = 125;

    private final EmployeeRepository employeeRepository;
    private final EmployeeUserDetailsService userDetailsService;

    public SsoAuthenticationFilter(EmployeeRepository employeeRepository,
            EmployeeUserDetailsService userDetailsService) {
        this.employeeRepository = employeeRepository;
        this.userDetailsService = userDetailsService;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {

        if (!headerSsoEnabled) {
            filterChain.doFilter(request, response);
            return;
        }

        // If already authenticated, proceed
        if (SecurityContextHolder.getContext().getAuthentication() != null &&
                SecurityContextHolder.getContext().getAuthentication().isAuthenticated()) {
            filterChain.doFilter(request, response);
            return;
        }

        String remoteUser = request.getHeader(ssoHeaderName);
        if (remoteUser == null || remoteUser.trim().isEmpty()) {
            filterChain.doFilter(request, response);
            return;
        }

        remoteUser = remoteUser.trim();
        // Trust ONLY verified socket/container address (never spoofable raw X-Forwarded-For headers)
        String clientIp = request.getRemoteAddr();

        if (!isTrustedProxy(clientIp)) {
            log.warn("Rejected SSO header '{}' from untrusted client IP: {}", ssoHeaderName, clientIp);
            filterChain.doFilter(request, response);
            return;
        }

        // The source address alone is not proof: behind a proxy chain it can be rewritten from X-Forwarded-For.
        // The gateway must also present the shared secret.
        if (!hasValidGatewaySecret(request)) {
            log.warn("Rejected SSO header '{}' from {}: gateway secret missing or wrong", ssoHeaderName, clientIp);
            filterChain.doFilter(request, response);
            return;
        }

        // Lookup employee by emp_id (enforce active AND not locked out)
        Employee emp = employeeRepository.findByEmpId(remoteUser).orElse(null);
        if (emp != null && emp.isActive() && !emp.isLocked()) {
            UserDetails userDetails = userDetailsService.loadUserByUsername(emp.getEmpId());
            UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
                    userDetails, null, userDetails.getAuthorities());
            auth.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
            SecurityContextHolder.getContext().setAuthentication(auth);
            log.info("SSO authenticated user '{}' ({}) via header {} from proxy {}",
                    emp.getEmpId(), emp.getNameEn(), ssoHeaderName, clientIp);
        } else {
            log.warn("SSO header provided unknown or inactive employee ID: {}", remoteUser);
        }

        filterChain.doFilter(request, response);
    }

    private boolean hasValidGatewaySecret(HttpServletRequest request) {
        if (sharedSecret == null || sharedSecret.isBlank()) {
            return false;
        }
        String presented = request.getHeader(secretHeaderName);
        if (presented == null) {
            return false;
        }
        return java.security.MessageDigest.isEqual(
                presented.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                sharedSecret.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    /**
     * True when every entry is a single address or a very small network, so that a whole office LAN
     * can never be trusted to assert identities.
     */
    public static boolean isNarrowProxyList(String config) {
        if (config == null || config.isBlank()) {
            return false;
        }
        for (String raw : config.split(",")) {
            String rule = raw.trim();
            if (rule.isEmpty()) {
                continue;
            }
            int slash = rule.indexOf('/');
            if (slash < 0) {
                continue;
            }
            int prefix;
            try {
                prefix = Integer.parseInt(rule.substring(slash + 1));
            } catch (NumberFormatException ex) {
                return false;
            }
            boolean v6 = rule.contains(":");
            if (prefix < (v6 ? MIN_IPV6_PREFIX : MIN_IPV4_PREFIX)) {
                return false;
            }
        }
        return true;
    }

    private boolean isTrustedProxy(String ip) {
        if (ip == null || ip.isBlank() || trustedProxiesConfig == null || trustedProxiesConfig.isBlank()) {
            return false;
        }
        List<String> trusted = Arrays.asList(trustedProxiesConfig.split(","));
        for (String t : trusted) {
            String rule = t.trim();
            if (rule.isEmpty() || "0.0.0.0/0".equals(rule) || "::/0".equals(rule)) {
                continue;
            }
            if (rule.equals(ip)) {
                return true;
            }
            try {
                if (new IpAddressMatcher(rule).matches(ip)) {
                    return true;
                }
            } catch (IllegalArgumentException ex) {
                log.warn("Ignoring invalid SSO trusted proxy rule '{}': {}", rule, ex.getMessage());
            }
        }
        return false;
    }

    public void setHeaderSsoEnabled(boolean headerSsoEnabled) {
        this.headerSsoEnabled = headerSsoEnabled;
    }

    public void setSsoHeaderName(String ssoHeaderName) {
        this.ssoHeaderName = ssoHeaderName;
    }

    public void setSharedSecret(String sharedSecret) {
        this.sharedSecret = sharedSecret;
    }

    public void setSecretHeaderName(String secretHeaderName) {
        this.secretHeaderName = secretHeaderName;
    }

    public void setTrustedProxiesConfig(String trustedProxiesConfig) {
        this.trustedProxiesConfig = trustedProxiesConfig;
    }
}
