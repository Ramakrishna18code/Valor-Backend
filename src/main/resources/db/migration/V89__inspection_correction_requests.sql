CREATE TABLE inspection_correction_requests (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    package_id BIGINT NOT NULL,
    requested_by_user_id BIGINT NOT NULL,
    reason VARCHAR(1000) NOT NULL,
    status VARCHAR(20) NOT NULL,
    created_at DATETIME NOT NULL,
    CONSTRAINT fk_inspection_correction_package FOREIGN KEY (package_id) REFERENCES inspection_packages(id) ON DELETE RESTRICT,
    CONSTRAINT fk_inspection_correction_user FOREIGN KEY (requested_by_user_id) REFERENCES users(id) ON DELETE RESTRICT
);
CREATE INDEX idx_inspection_correction_package_status ON inspection_correction_requests(package_id, status);
