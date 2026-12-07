ALTER TABLE service_quotation_items DROP CONSTRAINT ck_service_quotation_items_amounts;
ALTER TABLE service_quotation_items ADD CONSTRAINT ck_service_quotation_items_amounts
    CHECK (quantity > 0 AND unit_amount > 0 AND
           (line_amount = unit_amount * quantity OR
            (line_amount = 0 AND coverage_scope IN ('VISIT', 'LABOUR', 'PARTS'))));

ALTER TABLE invoice_line_items DROP CONSTRAINT ck_invoice_line_items_amounts;
ALTER TABLE invoice_line_items ADD CONSTRAINT ck_invoice_line_items_amounts
    CHECK (quantity > 0 AND unit_amount > 0 AND
           (line_amount = unit_amount * quantity OR line_amount = 0));
