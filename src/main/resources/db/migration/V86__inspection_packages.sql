CREATE TABLE inspection_packages (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    service_request_id BIGINT NOT NULL,
    technician_profile_id BIGINT NOT NULL,
    state VARCHAR(20) NOT NULL,
    version_number INT NOT NULL DEFAULT 1,
    lock_version BIGINT NOT NULL DEFAULT 0,
    inspection_json LONGTEXT NOT NULL,
    additional_work_json LONGTEXT NOT NULL,
    additional_team_json LONGTEXT NOT NULL,
    submitted_at DATETIME NULL,
    submission_key VARCHAR(120) NULL,
    created_at DATETIME NOT NULL,
    updated_at DATETIME NOT NULL,
    CONSTRAINT uk_inspection_package_request UNIQUE (service_request_id),
    CONSTRAINT fk_inspection_package_request FOREIGN KEY (service_request_id) REFERENCES service_requests(id) ON DELETE RESTRICT,
    CONSTRAINT fk_inspection_package_technician FOREIGN KEY (technician_profile_id) REFERENCES technician_profiles(id) ON DELETE RESTRICT
);
CREATE INDEX idx_inspection_package_technician ON inspection_packages(technician_profile_id, state);
