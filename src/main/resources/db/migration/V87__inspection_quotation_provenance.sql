ALTER TABLE service_quotations
    ADD COLUMN inspection_package_id BIGINT NULL,
    ADD COLUMN inspection_package_version INT NULL;

CREATE INDEX idx_service_quotation_inspection_package
    ON service_quotations (inspection_package_id, inspection_package_version);
