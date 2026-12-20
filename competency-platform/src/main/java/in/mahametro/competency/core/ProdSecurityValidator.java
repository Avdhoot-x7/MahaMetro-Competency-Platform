package in.mahametro.competency.core;

import in.mahametro.competency.auth.PasswordPolicy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Fail-closed startup guard for production deployments: refuses to boot if built-in dev BYOK secret
 * or weak/default bootstrap admin passwords are left active under @Profile("prod").
 */
@Component
@Profile("prod")
public class ProdSecurityValidator implements ApplicationRunner {

    private static final String DEFAULT_DEV_AI_SECRET = "MahaMetro-CoE-BYOK-Key-2026-Local";

    private final String aiSecret;
    private final String bootstrapAdminPassword;
    private final boolean demoDataEnabled;
    private final boolean ssoEnabled;
    private final String ssoTrustedProxies;
    private final String ssoSharedSecret;

    public ProdSecurityValidator(
            @Value("${app.ai.secret:MahaMetro-CoE-BYOK-Key-2026-Local}") String aiSecret,
            @Value("${app.bootstrap-admin.password:}") String bootstrapAdminPassword,
            @Value("${app.demo-data:false}") boolean demoDataEnabled,
            @Value("${app.sso.header-enabled:false}") boolean ssoEnabled,
            @Value("${app.sso.trusted-proxies:}") String ssoTrustedProxies,
            @Value("${app.sso.shared-secret:}") String ssoSharedSecret) {
        this.ssoSharedSecret = ssoSharedSecret;
        this.demoDataEnabled = demoDataEnabled;
        this.ssoEnabled = ssoEnabled;
        this.ssoTrustedProxies = ssoTrustedProxies;
        this.aiSecret = aiSecret;
        this.bootstrapAdminPassword = bootstrapAdminPassword;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!ContentCipher.isEnabled()) {
            throw new IllegalStateException(
                    "FATAL [prod]: CONTENT_KEY must be set so the question bank is encrypted at rest (openssl rand -base64 32).");
        }
        if (demoDataEnabled) {
            throw new IllegalStateException(
                    "FATAL [prod]: DEMO_DATA must be false in production. Demo accounts share a published password.");
        }
        if (ssoEnabled && !in.mahametro.competency.auth.SsoAuthenticationFilter.isNarrowProxyList(ssoTrustedProxies)) {
            throw new IllegalStateException(
                    "FATAL [prod]: SSO_TRUSTED_PROXIES must list the exact reverse-proxy address(es), not whole networks.");
        }
        if (ssoEnabled && (ssoSharedSecret == null || ssoSharedSecret.length() < 32)) {
            throw new IllegalStateException(
                    "FATAL [prod]: SSO_SHARED_SECRET (32+ characters) must be set when header single sign-on is enabled.");
        }
        if (aiSecret == null || aiSecret.isBlank() || DEFAULT_DEV_AI_SECRET.equals(aiSecret) || aiSecret.length() < 16) {
            throw new IllegalStateException(
                    "FATAL [prod]: Configure strong non-default APP_AI_SECRET (>= 16 chars) before starting in production.");
        }
        if (bootstrapAdminPassword != null && !bootstrapAdminPassword.isBlank()) {
            if ("Admin@12345".equals(bootstrapAdminPassword) || !PasswordPolicy.isStrong(bootstrapAdminPassword)) {
                throw new IllegalStateException(
                        "FATAL [prod]: ADMIN_PASSWORD must not be default 'Admin@12345' and must satisfy password policy.");
            }
        }
    }
}
