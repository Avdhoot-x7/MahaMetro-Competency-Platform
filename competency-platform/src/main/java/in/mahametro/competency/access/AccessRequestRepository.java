package in.mahametro.competency.access;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AccessRequestRepository extends JpaRepository<AccessRequest, Long> {

    List<AccessRequest> findAllByOrderByCreatedAtDesc();

    List<AccessRequest> findByStatusOrderByCreatedAtDesc(String status);

    List<AccessRequest> findByEmpIdOrderByCreatedAtDesc(String empId);

    long countByStatus(String status);
}
