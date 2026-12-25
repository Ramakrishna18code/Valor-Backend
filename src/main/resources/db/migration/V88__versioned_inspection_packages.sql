-- The foreign key on service_request_id depends on the unique index created
-- in V86. Replace it with a non-unique index before removing the uniqueness
-- constraint so MySQL can keep enforcing the foreign key.
CREATE INDEX idx_inspection_package_request ON inspection_packages(service_request_id);
ALTER TABLE inspection_packages DROP INDEX uk_inspection_package_request;
ALTER TABLE inspection_packages ADD COLUMN active BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE inspection_packages ADD COLUMN previous_package_id BIGINT NULL;
ALTER TABLE inspection_packages ADD CONSTRAINT fk_inspection_package_previous FOREIGN KEY (previous_package_id) REFERENCES inspection_packages(id) ON DELETE RESTRICT;
CREATE INDEX idx_inspection_package_active ON inspection_packages(service_request_id, active, version_number);
