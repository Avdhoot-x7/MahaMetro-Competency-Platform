package in.mahametro.competency.scoring;

import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TeamRatingRepository extends JpaRepository<TeamRating, Long> {

    List<TeamRating> findByEmployeeIdInAndStatusIn(Collection<Long> employeeIds, Collection<String> statuses);

    List<TeamRating> findByEmployeeIdOrderByIdDesc(Long employeeId);

    List<TeamRating> findByEmployeeIdAndStatusIn(Long employeeId, Collection<String> statuses);
}
