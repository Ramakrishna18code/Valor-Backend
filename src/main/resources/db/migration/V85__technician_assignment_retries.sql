CREATE TABLE technician_assignment_retries (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 service_request_id BIGINT NOT NULL,
 attempts INT NOT NULL DEFAULT 0,
 next_attempt_at DATETIME(6) NOT NULL,
 last_attempt_at DATETIME(6),
 last_outcome VARCHAR(500),
 status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
 created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
 CONSTRAINT uk_assignment_retry_request UNIQUE(service_request_id),
 CONSTRAINT fk_assignment_retry_request FOREIGN KEY(service_request_id) REFERENCES service_requests(id) ON DELETE CASCADE,
 CONSTRAINT ck_assignment_retry_status CHECK(status IN ('PENDING','ASSIGNED','STOPPED'))
);
CREATE INDEX idx_assignment_retry_due ON technician_assignment_retries(status,next_attempt_at);
