CREATE TABLE service_request_checklist_configurations (
 id BIGINT PRIMARY KEY AUTO_INCREMENT,
 service_request_id BIGINT NOT NULL UNIQUE,
 catalogue_template_id BIGINT NOT NULL,
 state VARCHAR(30) NOT NULL,
 version BIGINT NOT NULL DEFAULT 0,
 selected_item_ids TEXT NOT NULL,
 created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 CONSTRAINT fk_request_checklist_config_request FOREIGN KEY (service_request_id) REFERENCES service_requests(id),
 CONSTRAINT fk_request_checklist_config_template FOREIGN KEY (catalogue_template_id) REFERENCES checklist_templates(id)
);
