package in.mahametro.competency.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.EmployeeRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Collections;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.User;

@ExtendWith(MockitoExtension.class)
class SsoAuthenticationFilterTest {

    @Mock
    private EmployeeRepository employeeRepository;

    @Mock
    private EmployeeUserDetailsService userDetailsService;

    @Mock
    private HttpServletRequest request;

    @Mock
    private HttpServletResponse response;

    @Mock
    private FilterChain filterChain;

    private static final String GATEWAY_SECRET = "gateway-secret-for-tests-0123456789abcdef";
    private SsoAuthenticationFilter filter;
    private Employee testEmployee;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.clearContext();
        filter = new SsoAuthenticationFilter(employeeRepository, userDetailsService);
        filter.setSecretHeaderName("X-SSO-Gateway-Secret");
        filter.setSharedSecret(GATEWAY_SECRET);
        testEmployee = new Employee("EMP001", "Asha Kulkarni");
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void testSsoDisabledDoesNotAuthenticate() throws Exception {
        filter.setHeaderSsoEnabled(false);
        filter.setSsoHeaderName("X-Remote-User");

        filter.doFilterInternal(request, response, filterChain);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        verify(filterChain).doFilter(request, response);
        verifyNoInteractions(employeeRepository);
    }

    @Test
    void testSsoEnabledWithValidHeaderAndTrustedProxyAuthenticates() throws Exception {
        filter.setHeaderSsoEnabled(true);
        filter.setSsoHeaderName("X-Remote-User");
        filter.setTrustedProxiesConfig("127.0.0.1,::1");

        when(request.getHeader("X-Remote-User")).thenReturn("EMP001");
        when(request.getRemoteAddr()).thenReturn("127.0.0.1");
        when(request.getHeader("X-SSO-Gateway-Secret")).thenReturn(GATEWAY_SECRET);

        when(employeeRepository.findByEmpId("EMP001")).thenReturn(Optional.of(testEmployee));
        User userDetails = new User("EMP001", "secret",
                Collections.singletonList(new SimpleGrantedAuthority("ROLE_EMPLOYEE")));
        when(userDetailsService.loadUserByUsername("EMP001")).thenReturn(userDetails);

        filter.doFilterInternal(request, response, filterChain);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNotNull();
        assertThat(SecurityContextHolder.getContext().getAuthentication().getName()).isEqualTo("EMP001");
        assertThat(SecurityContextHolder.getContext().getAuthentication().getAuthorities())
                .extracting("authority").contains("ROLE_EMPLOYEE");
        verify(filterChain).doFilter(request, response);
    }

    @Test
    void testSsoRejectsUntrustedProxyIpAndIgnoresSpoofedXForwardedFor() throws Exception {
        filter.setHeaderSsoEnabled(true);
        filter.setSsoHeaderName("X-Remote-User");
        filter.setTrustedProxiesConfig("127.0.0.1,10.0.0.0/8");

        when(request.getHeader("X-Remote-User")).thenReturn("EMP001");
        lenient().when(request.getHeader("X-Forwarded-For")).thenReturn("127.0.0.1"); // spoofed header ignored
        when(request.getRemoteAddr()).thenReturn("203.0.113.195"); // external untrusted remote addr

        filter.doFilterInternal(request, response, filterChain);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        verify(filterChain).doFilter(request, response);
        verifyNoInteractions(employeeRepository);
    }

    @Test
    void testSsoMatchesCidrRangeProperly() throws Exception {
        filter.setHeaderSsoEnabled(true);
        filter.setSsoHeaderName("X-Remote-User");
        filter.setTrustedProxiesConfig("10.0.0.0/8");

        when(request.getHeader("X-Remote-User")).thenReturn("EMP001");
        when(request.getRemoteAddr()).thenReturn("10.42.5.12");
        when(request.getHeader("X-SSO-Gateway-Secret")).thenReturn(GATEWAY_SECRET);

        when(employeeRepository.findByEmpId("EMP001")).thenReturn(Optional.of(testEmployee));
        User userDetails = new User("EMP001", "secret",
                Collections.singletonList(new SimpleGrantedAuthority("ROLE_EMPLOYEE")));
        when(userDetailsService.loadUserByUsername("EMP001")).thenReturn(userDetails);

        filter.doFilterInternal(request, response, filterChain);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNotNull();
        verify(filterChain).doFilter(request, response);
    }

    @Test
    void testSsoUnknownEmployeePassesThrough() throws Exception {
        filter.setHeaderSsoEnabled(true);
        filter.setSsoHeaderName("X-Remote-User");
        filter.setTrustedProxiesConfig("127.0.0.1");

        when(request.getHeader("X-Remote-User")).thenReturn("UNKNOWN-USER");
        when(request.getRemoteAddr()).thenReturn("127.0.0.1");
        when(request.getHeader("X-SSO-Gateway-Secret")).thenReturn(GATEWAY_SECRET);

        when(employeeRepository.findByEmpId("UNKNOWN-USER")).thenReturn(Optional.empty());

        filter.doFilterInternal(request, response, filterChain);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        verify(filterChain).doFilter(request, response);
    }

    @Test
    void testSsoRejectsTrustedAddressWithoutGatewaySecret() throws Exception {
        filter.setHeaderSsoEnabled(true);
        filter.setSsoHeaderName("X-Remote-User");
        filter.setTrustedProxiesConfig("127.0.0.1");

        when(request.getHeader("X-Remote-User")).thenReturn("ADMIN");
        when(request.getRemoteAddr()).thenReturn("127.0.0.1");
        when(request.getHeader("X-SSO-Gateway-Secret")).thenReturn("wrong-secret");

        filter.doFilterInternal(request, response, filterChain);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        verifyNoInteractions(employeeRepository);
        verify(filterChain).doFilter(request, response);
    }

    @Test
    void testSsoRefusesEverythingWhenNoSecretConfigured() throws Exception {
        filter.setHeaderSsoEnabled(true);
        filter.setSsoHeaderName("X-Remote-User");
        filter.setTrustedProxiesConfig("127.0.0.1");
        filter.setSharedSecret("");

        when(request.getHeader("X-Remote-User")).thenReturn("ADMIN");
        when(request.getRemoteAddr()).thenReturn("127.0.0.1");

        filter.doFilterInternal(request, response, filterChain);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        verifyNoInteractions(employeeRepository);
    }

    @Test
    void testNarrowProxyListRule() {
        assertThat(SsoAuthenticationFilter.isNarrowProxyList("127.0.0.1,::1")).isTrue();
        assertThat(SsoAuthenticationFilter.isNarrowProxyList("10.1.2.3,10.1.2.8/29")).isTrue();
        assertThat(SsoAuthenticationFilter.isNarrowProxyList("10.0.0.0/8")).isFalse();
        assertThat(SsoAuthenticationFilter.isNarrowProxyList("127.0.0.1,192.168.0.0/16")).isFalse();
        assertThat(SsoAuthenticationFilter.isNarrowProxyList("")).isFalse();
    }
}
