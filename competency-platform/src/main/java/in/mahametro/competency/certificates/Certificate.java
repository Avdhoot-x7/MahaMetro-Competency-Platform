package in.mahametro.competency.certificates;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;

/** One issued certificate of assessment. The code is printed on the PDF and checked at /verify/{code}. */
@Entity
@Table(name = "certificate")
public class Certificate {

    @Id
    @Column(length = 20)
    private String code;

    @Column(name = "attempt_id", nullable = false, unique = true)
    private Long attemptId;

    @Column(name = "employee_id", nullable = false)
    private Long employeeId;

    @Column(name = "issued_at", nullable = false)
    private LocalDateTime issuedAt;

    @Column(nullable = false)
    private boolean revoked = false;

    protected Certificate() {}

    public Certificate(String code, Long attemptId, Long employeeId, LocalDateTime issuedAt) {
        this.code = code;
        this.attemptId = attemptId;
        this.employeeId = employeeId;
        this.issuedAt = issuedAt;
    }

    public String getCode() { return code; }
    public Long getAttemptId() { return attemptId; }
    public Long getEmployeeId() { return employeeId; }
    public LocalDateTime getIssuedAt() { return issuedAt; }
    public boolean isRevoked() { return revoked; }
    public void setRevoked(boolean revoked) { this.revoked = revoked; }
}
