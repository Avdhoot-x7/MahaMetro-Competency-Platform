package in.mahametro.competency.questions;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SectionLockRepository extends JpaRepository<SectionLock, Long> {
    List<SectionLock> findByRoleKindOrderByLockedAtAsc(String roleKind);
    Optional<SectionLock> findByRoleKindAndSectionKey(String roleKind, String sectionKey);
    List<SectionLock> findAllByOrderByRoleKindAscLockedAtAsc();
}
