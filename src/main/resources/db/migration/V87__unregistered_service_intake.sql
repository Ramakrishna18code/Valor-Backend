ALTER TABLE service_requests ADD COLUMN recipient_name varchar(160);
ALTER TABLE service_requests ADD COLUMN recipient_phone varchar(10);
ALTER TABLE service_requests ADD COLUMN unregistered_site_address varchar(500);
ALTER TABLE service_requests DROP CONSTRAINT ck_service_requests_lift_required;
ALTER TABLE service_requests ADD CONSTRAINT ck_service_requests_lift_required CHECK (
  service_type = 'INSTALLATION' OR lift_id IS NOT NULL OR
  (recipient_name IS NOT NULL AND recipient_phone IS NOT NULL AND unregistered_site_address IS NOT NULL)
);
