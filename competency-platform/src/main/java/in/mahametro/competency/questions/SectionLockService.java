package in.mahametro.competency.questions;

import in.mahametro.competency.core.AuditService;
import in.mahametro.competency.employees.Employee;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Manages exclusive active section locks so concurrent Programmers and Approvers
 * only work on unclaimed sections or their own claimed section (one at a time).
 */
@Service
public class SectionLockService {

    public record SectionDefinition(String key, String titleEn, String titleMr, String defaultCompetency) {}

    public static final List<SectionDefinition> SECTIONS = List.of(
            new SectionDefinition("train_ops", "Train Operations & Cab Safety", "ट्रेन ऑपरेशन्स आणि कॅब सुरक्षा", "D04"),
            new SectionDefinition("station_control", "Station Control & Revenue Operations", "स्टेशन नियंत्रण आणि महसूल कामकाज", "D01"),
            new SectionDefinition("signaling_telecom", "Signaling, Interlocking & Telecom", "सिग्नलिंग, इंटरलॉकिंग आणि टेलिकॉम", "D05"),
            new SectionDefinition("rolling_stock", "Rolling Stock & Traction Power", "रोलिंग स्टॉक आणि ट्रॅक्शन वीज", "D03"),
            new SectionDefinition("safety_fire", "Safety Protocols, Fire & Emergency Response", "सुरक्षा कार्यपद्धती, अग्निशामन व आपत्कालीन कृती", "C01"),
            new SectionDefinition("workplace_ethics", "Workplace Ethics, PoSH & Conduct", "कामाच्या ठिकाणची नैतिकता, PoSH आणि आचारसंहिता", "B01")
    );

    private final SectionLockRepository locks;
    private final AuditService audit;

    public SectionLockService(SectionLockRepository locks, AuditService audit) {
        this.locks = locks;
        this.audit = audit;
    }

    public List<SectionDefinition> getAllSections() {
        return SECTIONS;
    }

    public Map<String, SectionDefinition> getSectionMap() {
        Map<String, SectionDefinition> map = new LinkedHashMap<>();
        for (SectionDefinition s : SECTIONS) {
            map.put(s.key(), s);
        }
        return map;
    }

    public Map<String, SectionLock> getLocksByKind(String roleKind) {
        Map<String, SectionLock> map = new LinkedHashMap<>();
        for (SectionLock l : locks.findByRoleKindOrderByLockedAtAsc(roleKind)) {
            map.put(l.getSectionKey(), l);
        }
        return map;
    }

    public Optional<SectionLock> getActiveLockForUser(String roleKind, String empId) {
        return locks.findByRoleKindOrderByLockedAtAsc(roleKind).stream()
                .filter(l -> l.getLockedByEmpId().equalsIgnoreCase(empId))
                .findFirst();
    }

    /**
     * Claims a section exclusively for this actor (one active section per user per roleKind).
     * Automatically releases any other section currently claimed by the same actor.
     */
    @Transactional
    public SectionLock claimSection(String roleKind, String sectionKey, Employee actor, String notes) {
        Optional<SectionLock> existingOpt = locks.findByRoleKindAndSectionKey(roleKind, sectionKey);
        if (existingOpt.isPresent()) {
            SectionLock existing = existingOpt.get();
            if (!existing.getLockedByEmpId().equalsIgnoreCase(actor.getEmpId())) {
                throw new WorkflowException("Section '" + sectionKey + "' is currently claimed by "
                        + existing.getLockedByName() + " (" + existing.getLockedByEmpId() + "). Choose another available section.");
            }
            existing.setLockedAt(LocalDateTime.now());
            return locks.save(existing);
        }

        // Enforce "choose one at a time": release any other section held by the same user in this role
        List<SectionLock> mine = locks.findByRoleKindOrderByLockedAtAsc(roleKind).stream()
                .filter(l -> l.getLockedByEmpId().equalsIgnoreCase(actor.getEmpId()))
                .toList();
        if (!mine.isEmpty()) {
            locks.deleteAll(mine);
            locks.flush();
        }

        try {
            SectionLock created = locks.save(new SectionLock(roleKind, sectionKey, actor.getEmpId(), actor.getNameEn(), notes));
            locks.flush();
            audit.record(actor.getEmpId(), "section_claimed", "section_lock", roleKind + ":" + sectionKey, actor.getNameEn());
            return created;
        } catch (DataIntegrityViolationException ex) {
            throw new WorkflowException("Section '" + sectionKey + "' was just claimed by another colleague. Please pick another available section.");
        }
    }

    @Transactional
    public void releaseSection(String roleKind, String sectionKey, Employee actor, boolean overrideAllowed) {
        locks.findByRoleKindAndSectionKey(roleKind, sectionKey).ifPresent(lock -> {
            if (!lock.getLockedByEmpId().equalsIgnoreCase(actor.getEmpId()) && !overrideAllowed) {
                throw new WorkflowException("Only " + lock.getLockedByEmpId() + " or Assessment Cell can release this lock.");
            }
            locks.delete(lock);
            audit.record(actor.getEmpId(), "section_released", "section_lock", roleKind + ":" + sectionKey,
                    "Was held by " + lock.getLockedByEmpId());
        });
    }

    public List<SectionLock> listAllLocks() {
        return locks.findAllByOrderByRoleKindAscLockedAtAsc();
    }
}
