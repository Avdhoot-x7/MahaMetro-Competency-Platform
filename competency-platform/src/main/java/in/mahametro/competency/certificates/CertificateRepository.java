package in.mahametro.competency.certificates;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CertificateRepository extends JpaRepository<Certificate, String> {
    Optional<Certificate> findByAttemptId(Long attemptId);
}
