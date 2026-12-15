ALTER TABLE service_quotations DROP CONSTRAINT ck_service_quotations_amounts;
ALTER TABLE service_quotations ADD COLUMN listed_subtotal DECIMAL(12,2) NOT NULL DEFAULT 0.00;
ALTER TABLE service_quotations ADD COLUMN covered_amount DECIMAL(12,2) NOT NULL DEFAULT 0.00;
ALTER TABLE service_quotations ADD COLUMN payable_subtotal DECIMAL(12,2) NOT NULL DEFAULT 0.00;
ALTER TABLE service_quotations ADD COLUMN payable_total DECIMAL(12,2) NOT NULL DEFAULT 0.00;
ALTER TABLE service_quotations ADD COLUMN financial_status VARCHAR(24) NOT NULL DEFAULT 'CUSTOMER_PAYABLE';
UPDATE service_quotations SET listed_subtotal=subtotal, payable_subtotal=subtotal, payable_total=total_amount WHERE listed_subtotal=0 AND subtotal>0;
ALTER TABLE service_quotations ADD CONSTRAINT ck_service_quotations_financial_breakdown CHECK (listed_subtotal>=0 AND covered_amount>=0 AND covered_amount<=listed_subtotal AND payable_subtotal=listed_subtotal-covered_amount AND payable_total=payable_subtotal+tax_amount);
CREATE TABLE service_quotation_groups (
 id BIGINT PRIMARY KEY AUTO_INCREMENT,
 quotation_id BIGINT NOT NULL,
 category_label VARCHAR(160) NOT NULL,
 subcategory_label VARCHAR(160) NOT NULL,
 display_order INT NOT NULL,
 CONSTRAINT fk_sq_groups_quotation FOREIGN KEY (quotation_id) REFERENCES service_quotations(id) ON DELETE RESTRICT
);
CREATE INDEX idx_sq_groups_quotation_order ON service_quotation_groups(quotation_id,display_order,id);
ALTER TABLE service_quotation_items ADD COLUMN group_id BIGINT NULL;
ALTER TABLE service_quotation_items MODIFY COLUMN pricing_code VARCHAR(80) NULL;
ALTER TABLE service_quotation_items ADD COLUMN display_order INT NOT NULL DEFAULT 0;
ALTER TABLE service_quotation_items ADD COLUMN pricing_mode VARCHAR(16) NOT NULL DEFAULT 'CATALOGUE';
ALTER TABLE service_quotation_items ADD COLUMN listed_unit_amount DECIMAL(12,2) NULL;
ALTER TABLE service_quotation_items ADD COLUMN listed_line_amount DECIMAL(12,2) NULL;
ALTER TABLE service_quotation_items ADD COLUMN covered_amount DECIMAL(12,2) NOT NULL DEFAULT 0.00;
ALTER TABLE service_quotation_items ADD COLUMN payable_amount DECIMAL(12,2) NULL;
ALTER TABLE service_quotation_items ADD CONSTRAINT fk_sq_items_group FOREIGN KEY (group_id) REFERENCES service_quotation_groups(id) ON DELETE RESTRICT;
UPDATE service_quotation_items SET listed_unit_amount=unit_amount, listed_line_amount=line_amount, payable_amount=line_amount WHERE listed_unit_amount IS NULL;
