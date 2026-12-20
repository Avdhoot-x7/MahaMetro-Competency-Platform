package in.mahametro.competency.core;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Writes the audit trail. Call it for every change to roles, questions, tests and scores.
 *
 * Every line is chained to the one before it: it stores the previous line's SHA-256 fingerprint and
 * its own fingerprint over all its fields. Changing or deleting any stored line breaks the chain,
 * which {@link AuditChainVerifier} reports. The chain head row is locked while a line is added, so
 * lines are chained in a single order even with several servers.
 */
@Service
public class AuditService {

    static final DateTimeFormatter HASH_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSSSS");

    private final AuditLogRepository logs;
    private AuditChainHeadRepository chainHeads;

    public AuditService(AuditLogRepository logs) {
        this.logs = logs;
    }

    @Autowired(required = false)
    public void setChainHeads(AuditChainHeadRepository chainHeads) {
        this.chainHeads = chainHeads;
    }

    @Transactional
    public void record(String actor, String action, String entity, Object entityId, String detail) {
        String a = clip(actor, 30);
        String act = clip(action, 60);
        String ent = clip(entity, 40);
        String id = clip(String.valueOf(entityId), 40);
        String text = clip(detail, 2000);
        AuditLog line = new AuditLog(a, act, ent, id, text);
        LocalDateTime at = LocalDateTime.now().truncatedTo(ChronoUnit.MICROS);
        line.setAt(at);

        if (chainHeads == null) {
            logs.save(line);
            return;
        }
        AuditChainHead head = chainHeads.lockById(1).orElseGet(() -> chainHeads.save(new AuditChainHead(1)));
        String prev = head.getLastHash();
        line.setPrevHash(prev);
        line.setRowHash(fingerprint(prev, at, a, act, ent, id, text));
        AuditLog saved = logs.save(line);
        head.setLastHash(saved.getRowHash());
        head.setLastId(saved.getId());
        chainHeads.save(head);
    }

    /** SHA-256 over the previous fingerprint and every field of the line, in a fixed layout. */
    public static String fingerprint(String prevHash, LocalDateTime at, String actor, String action,
                                     String entity, String entityId, String detail) {
        String canonical = String.join("\u001f",
                nz(prevHash), at == null ? "" : HASH_TIME.format(at), nz(actor), nz(action), nz(entity), nz(entityId), nz(detail));
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private static String clip(String s, int max) {
        String v = s == null ? "" : s;
        return v.length() > max ? v.substring(0, max) : v;
    }
}
