ALTER TABLE inspection_packages DROP INDEX uk_inspection_package_request;
ALTER TABLE inspection_packages ADD COLUMN active BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE inspection_packages ADD COLUMN previous_package_id BIGINT NULL;
ALTER TABLE inspection_packages ADD CONSTRAINT fk_inspection_package_previous FOREIGN KEY (previous_package_id) REFERENCES inspection_packages(id) ON DELETE RESTRICT;
CREATE INDEX idx_inspection_package_active ON inspection_packages(service_request_id, active, version_number);
