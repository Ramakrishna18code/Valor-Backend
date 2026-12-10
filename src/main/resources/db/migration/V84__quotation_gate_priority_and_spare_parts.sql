UPDATE service_requests SET priority='HIGH' WHERE priority='EMERGENCY';
ALTER TABLE service_requests DROP CONSTRAINT ck_service_requests_priority;
ALTER TABLE service_requests ADD CONSTRAINT ck_service_requests_priority CHECK (priority IN ('LOW','MEDIUM','HIGH'));

ALTER TABLE service_requests DROP CONSTRAINT ck_service_requests_status;
ALTER TABLE service_requests ADD CONSTRAINT ck_service_requests_status CHECK (status IN ('PENDING','ASSIGNED','ACCEPTED','ON_THE_WAY','REACHED_SITE','DIAGNOSIS','QUOTATION_REQUESTED','REPAIR_IN_PROGRESS','WAITING_FOR_PARTS','TESTING','COMPLETED','CANCELLED'));
ALTER TABLE service_status_history DROP CONSTRAINT ck_service_status_history_from_status;
ALTER TABLE service_status_history ADD CONSTRAINT ck_service_status_history_from_status CHECK (from_status IN ('PENDING','ASSIGNED','ACCEPTED','ON_THE_WAY','REACHED_SITE','DIAGNOSIS','QUOTATION_REQUESTED','REPAIR_IN_PROGRESS','WAITING_FOR_PARTS','TESTING','COMPLETED','CANCELLED'));
ALTER TABLE service_status_history DROP CONSTRAINT ck_service_status_history_to_status;
ALTER TABLE service_status_history ADD CONSTRAINT ck_service_status_history_to_status CHECK (to_status IN ('PENDING','ASSIGNED','ACCEPTED','ON_THE_WAY','REACHED_SITE','DIAGNOSIS','QUOTATION_REQUESTED','REPAIR_IN_PROGRESS','WAITING_FOR_PARTS','TESTING','COMPLETED','CANCELLED'));

ALTER TABLE service_inspections ADD COLUMN spare_parts_required BOOLEAN NOT NULL DEFAULT FALSE;
UPDATE service_inspections SET spare_parts_required=TRUE WHERE required_spare_parts IS NOT NULL AND TRIM(required_spare_parts)<>'';
ALTER TABLE service_inspections DROP COLUMN required_spare_parts;

ALTER TABLE service_quotations DROP CONSTRAINT ck_service_quotations_amounts;
ALTER TABLE service_quotations ADD CONSTRAINT ck_service_quotations_amounts CHECK (subtotal >= 0 AND tax_amount >= 0 AND total_amount = subtotal + tax_amount);
ALTER TABLE service_quotation_items DROP CONSTRAINT ck_service_quotation_items_amounts;
ALTER TABLE service_quotation_items ADD CONSTRAINT ck_service_quotation_items_amounts CHECK
    (quantity > 0 AND unit_amount >= 0 AND
     (line_amount = unit_amount * quantity OR
      (line_amount = 0 AND coverage_scope IN ('VISIT','LABOUR','PARTS'))));
ALTER TABLE invoice_line_items DROP CONSTRAINT ck_invoice_line_items_amounts;
ALTER TABLE invoice_line_items ADD CONSTRAINT ck_invoice_line_items_amounts CHECK
    (quantity > 0 AND unit_amount >= 0 AND
     (line_amount = unit_amount * quantity OR line_amount = 0));
