package in.mahametro.competency.access;

import in.mahametro.competency.core.RateLimiterService;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;

/**
 * One-time codes that confirm an email address or a mobile number on the registration form.
 *
 * Email goes through any SMTP server (a Gmail account with an app password works and is free for low volumes:
 * set SPRING_MAIL_HOST=smtp.gmail.com, SPRING_MAIL_PORT=587, SPRING_MAIL_USERNAME, SPRING_MAIL_PASSWORD and
 * SPRING_MAIL_PROPERTIES_MAIL_SMTP_STARTTLS_ENABLE=true). SMS needs a gateway: set app.sms.url to its send address
 * with {mobile} and {text} placeholders. On a developer PC with no sender set up, the code is shown on screen instead.
 *
 * Codes live in memory for 10 minutes, are stored hashed, allow 5 tries, and a confirmed address stays confirmed
 * for 30 minutes so the person can finish the form.
 */
@Service
public class OtpService {

    public static final String EMAIL = "email";
    public static final String MOBILE = "mobile";

    private static final Logger log = LoggerFactory.getLogger(OtpService.class);
    private static final Duration CODE_LIFE = Duration.ofMinutes(10);
    private static final Duration VERIFIED_LIFE = Duration.ofMinutes(30);
    private static final int MAX_TRIES = 5;

    /** Result of a send: whether it went out, a message for the person, and the code itself only in developer mode. */
    public record SendResult(boolean ok, String message, String devCode) {}

    private record Entry(byte[] hash, Instant expires, int tries, Instant verifiedUntil) {}

    private final Map<String, Entry> entries = new ConcurrentHashMap<>();
    private final SecureRandom random = new SecureRandom();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();
    private final ObjectProvider<JavaMailSender> mailSender;
    private final RateLimiterService rateLimiter;
    private final boolean devMode;
    private final String smsUrl;
    private final String mailFrom;

    public OtpService(ObjectProvider<JavaMailSender> mailSender,
                      RateLimiterService rateLimiter,
                      Environment environment,
                      @Value("${app.demo-data:false}") boolean demoData,
                      @Value("${app.sms.url:}") String smsUrl,
                      @Value("${app.mail.from:${spring.mail.username:}}") String mailFrom) {
        this.mailSender = mailSender;
        this.rateLimiter = rateLimiter;
        this.devMode = demoData && !environment.matchesProfiles("prod");
        this.smsUrl = smsUrl == null ? "" : smsUrl.trim();
        this.mailFrom = mailFrom == null ? "" : mailFrom.trim();
    }

    public boolean emailReady() { return mailSender.getIfAvailable() != null || devMode; }

    public boolean smsReady() { return !smsUrl.isEmpty() || devMode; }

    public static String normalise(String channel, String target) {
        if (target == null) return "";
        String t = target.trim();
        if (MOBILE.equals(channel)) {
            String digits = t.replaceAll("[^0-9]", "");
            if (digits.length() == 12 && digits.startsWith("91")) digits = digits.substring(2);
            if (digits.length() == 11 && digits.startsWith("0")) digits = digits.substring(1);
            return digits;
        }
        return t.toLowerCase(Locale.ROOT);
    }

    public static boolean validTarget(String channel, String normalised) {
        if (MOBILE.equals(channel)) return normalised.matches("[6-9]\\d{9}");
        return normalised.length() <= 160 && normalised.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+");
    }

    public SendResult send(String channel, String rawTarget, String clientKey) {
        if (!EMAIL.equals(channel) && !MOBILE.equals(channel)) return new SendResult(false, "Unknown channel.", null);
        String target = normalise(channel, rawTarget);
        if (!validTarget(channel, target)) {
            return new SendResult(false, MOBILE.equals(channel)
                    ? "Enter a 10-digit Indian mobile number." : "Enter a valid email address.", null);
        }
        if (!rateLimiter.allow("otp-target:" + channel + ":" + target, 4, 900)
                || !rateLimiter.allow("otp-ip:" + clientKey, 12, 900)) {
            return new SendResult(false, "Too many codes requested. Please wait 15 minutes.", null);
        }
        if (entries.size() > 5000) {
            Instant now = Instant.now();
            entries.entrySet().removeIf(en -> now.isAfter(en.getValue().expires().plus(VERIFIED_LIFE)));
        }
        String code = String.format("%06d", random.nextInt(1_000_000));
        String text = "Your Maha Metro Competency Portal verification code is " + code
                + ". It is valid for 10 minutes. Do not share it with anyone.";
        boolean sent = false;
        try {
            if (EMAIL.equals(channel)) {
                JavaMailSender sender = mailSender.getIfAvailable();
                if (sender != null) {
                    SimpleMailMessage msg = new SimpleMailMessage();
                    if (!mailFrom.isEmpty()) msg.setFrom(mailFrom);
                    msg.setTo(target);
                    msg.setSubject("Maha Metro portal - verification code " + code);
                    msg.setText(text);
                    sender.send(msg);
                    sent = true;
                }
            } else if (!smsUrl.isEmpty()) {
                String url = smsUrl.replace("{mobile}", URLEncoder.encode(target, StandardCharsets.UTF_8))
                        .replace("{text}", URLEncoder.encode(text, StandardCharsets.UTF_8));
                HttpResponse<Void> resp = http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10)).GET().build(),
                        HttpResponse.BodyHandlers.discarding());
                sent = resp.statusCode() / 100 == 2;
            }
        } catch (Exception e) {
            log.warn("Verification code could not be sent by {}: {}", channel, e.getMessage());
            sent = false;
        }
        if (!sent && !devMode) {
            return new SendResult(false, EMAIL.equals(channel)
                    ? "Email codes are not available right now. Please try again later or contact the IT administrator."
                    : "SMS codes are not available right now. Please try again later or contact the IT administrator.", null);
        }
        entries.put(channel + ":" + target, new Entry(hash(code), Instant.now().plus(CODE_LIFE), 0, null));
        String where = EMAIL.equals(channel) ? target : "+91 " + target.substring(0, 2) + "******" + target.substring(8);
        if (sent) return new SendResult(true, "Code sent to " + where + ".", null);
        return new SendResult(true, "Test mode: no email/SMS service is set up on this computer, so the code is shown here.", code);
    }

    /** Checks a code. Returns null when it matches, otherwise a short reason. */
    public String verify(String channel, String rawTarget, String code) {
        String key = channel + ":" + normalise(channel, rawTarget);
        Entry e = entries.get(key);
        if (e == null || e.hash() == null) return "Request a code first.";
        if (Instant.now().isAfter(e.expires())) {
            entries.remove(key);
            return "The code has expired. Request a new one.";
        }
        if (e.tries() >= MAX_TRIES) return "Too many wrong tries. Request a new code.";
        String c = code == null ? "" : code.trim();
        if (!MessageDigest.isEqual(e.hash(), hash(c))) {
            entries.put(key, new Entry(e.hash(), e.expires(), e.tries() + 1, null));
            return "That code is not right. " + (MAX_TRIES - e.tries() - 1) + " tries left.";
        }
        entries.put(key, new Entry(null, e.expires(), e.tries(), Instant.now().plus(VERIFIED_LIFE)));
        return null;
    }

    public boolean isVerified(String channel, String rawTarget) {
        Entry e = entries.get(channel + ":" + normalise(channel, rawTarget));
        return e != null && e.verifiedUntil() != null && Instant.now().isBefore(e.verifiedUntil());
    }

    /** Forget a confirmation once it has been used, so it cannot be reused for a second request. */
    public void consume(String channel, String rawTarget) {
        entries.remove(channel + ":" + normalise(channel, rawTarget));
    }

    private static byte[] hash(String code) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(("mm-otp:" + code).getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
