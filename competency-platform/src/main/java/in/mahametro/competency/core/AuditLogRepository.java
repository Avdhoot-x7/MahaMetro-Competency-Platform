package in.mahametro.competency.core;

import java.time.LocalDateTime;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AuditLogRepository extends JpaRepository<AuditLog, Long> {

    List<AuditLog> findTop15ByOrderByAtDesc();

    Page<AuditLog> findAllByOrderByAtDesc(Pageable pageable);

    Page<AuditLog> findByActorContainingIgnoreCaseOrActionContainingIgnoreCaseOrEntityContainingIgnoreCaseOrderByAtDesc(
            String actor, String action, String entity, Pageable pageable);

    @Query("""
            SELECT a FROM AuditLog a
            WHERE (:q IS NULL OR :q = ''
                   OR LOWER(a.actor) LIKE LOWER(CONCAT('%', :q, '%'))
                   OR LOWER(a.action) LIKE LOWER(CONCAT('%', :q, '%'))
                   OR LOWER(a.entity) LIKE LOWER(CONCAT('%', :q, '%'))
                   OR LOWER(a.detail) LIKE LOWER(CONCAT('%', :q, '%')))
              AND (:action IS NULL OR :action = '' OR LOWER(a.action) LIKE LOWER(CONCAT('%', :action, '%')))
              AND (:fromAt IS NULL OR a.at >= :fromAt)
              AND (:toAt IS NULL OR a.at <= :toAt)
            ORDER BY a.at DESC
            """)
    Page<AuditLog> searchFiltered(@Param("q") String q,
                                  @Param("action") String action,
                                  @Param("fromAt") LocalDateTime fromAt,
                                  @Param("toAt") LocalDateTime toAt,
                                  Pageable pageable);
}
