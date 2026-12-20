package in.mahametro.competency.questions;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.LocalDateTime;

/** Stores encrypted BYOK API credentials per programmer or shared Assessment Cell profile. */
@Entity
@Table(name = "ai_provider_config")
public class AiProviderConfig {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String ownerEmpId;
    private String provider;
    private String modelName = "";
    private String apiEndpoint = "";
    private String encryptedKey = "";
    private String keyHint = "";
    private boolean active = true;
    private LocalDateTime updatedAt;

    protected AiProviderConfig() {}

    public AiProviderConfig(String ownerEmpId, String provider) {
        this.ownerEmpId = ownerEmpId;
        this.provider = provider;
    }

    @PrePersist
    @PreUpdate
    void touch() {
        updatedAt = LocalDateTime.now();
    }

    public Long getId() { return id; }
    public String getOwnerEmpId() { return ownerEmpId; }
    public void setOwnerEmpId(String ownerEmpId) { this.ownerEmpId = ownerEmpId; }
    public String getProvider() { return provider; }
    public void setProvider(String provider) { this.provider = provider; }
    public String getModelName() { return modelName; }
    public void setModelName(String modelName) { this.modelName = modelName != null ? modelName : ""; }
    public String getApiEndpoint() { return apiEndpoint; }
    public void setApiEndpoint(String apiEndpoint) { this.apiEndpoint = apiEndpoint != null ? apiEndpoint : ""; }
    public String getEncryptedKey() { return encryptedKey; }
    public void setEncryptedKey(String encryptedKey) { this.encryptedKey = encryptedKey != null ? encryptedKey : ""; }
    public String getKeyHint() { return keyHint; }
    public void setKeyHint(String keyHint) { this.keyHint = keyHint != null ? keyHint : ""; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
}
