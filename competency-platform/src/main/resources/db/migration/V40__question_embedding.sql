-- Stored embedding vectors for the meaning-based duplicate check (filled only when an embedding key is saved).
CREATE TABLE question_embedding (
    question_id BIGINT NOT NULL PRIMARY KEY,
    vec MEDIUMTEXT NOT NULL,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);
