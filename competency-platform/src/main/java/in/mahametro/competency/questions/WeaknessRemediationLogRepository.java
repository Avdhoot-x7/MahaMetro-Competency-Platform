package in.mahametro.competency.questions;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface WeaknessRemediationLogRepository extends JpaRepository<WeaknessRemediationLog, Long> {
    List<WeaknessRemediationLog> findTop20ByOrderByCreatedAtDesc();
}
