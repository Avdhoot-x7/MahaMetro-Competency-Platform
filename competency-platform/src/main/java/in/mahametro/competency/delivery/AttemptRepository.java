package in.mahametro.competency.delivery;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AttemptRepository extends JpaRepository<Attempt, Long> {

    List<Attempt> findByTestIdOrderByStartedAtDesc(Long testId);

    long countByTestId(Long testId);

    List<Attempt> findByTestIdAndEmployeeIdOrderByStartedAtDesc(Long testId, Long employeeId);

    long countByTestIdAndEmployeeIdAndStatusNot(Long testId, Long employeeId, String status);

    Optional<Attempt> findFirstByTestIdAndEmployeeIdAndStatus(Long testId, Long employeeId, String status);

    List<Attempt> findByEmployeeIdOrderByStartedAtDesc(Long employeeId);

    List<Attempt> findByStatusOrderBySubmittedAtDesc(String status);

    List<Attempt> findByStatusOrderByStartedAtDesc(String status);

    long countByStatus(String status);

    List<Attempt> findByStatusNotOrderBySubmittedAtDesc(String status);

    /** In-progress attempts whose deadline has passed, oldest first. */
    List<Attempt> findTop200ByStatusAndDeadlineAtBeforeOrderByDeadlineAtAsc(String status, java.time.LocalDateTime cutoff);
}
