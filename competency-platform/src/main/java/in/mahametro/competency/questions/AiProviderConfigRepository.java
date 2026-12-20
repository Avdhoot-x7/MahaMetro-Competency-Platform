package in.mahametro.competency.questions;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AiProviderConfigRepository extends JpaRepository<AiProviderConfig, Long> {
    List<AiProviderConfig> findByOwnerEmpIdOrderByProviderAsc(String ownerEmpId);
    Optional<AiProviderConfig> findByOwnerEmpIdAndProvider(String ownerEmpId, String provider);
}
