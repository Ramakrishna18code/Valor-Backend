CREATE TABLE checklist_response_events (
  id bigint PRIMARY KEY AUTO_INCREMENT,
  job_checklist_id bigint NOT NULL,
  item_id bigint NOT NULL,
  technician_profile_id bigint NOT NULL,
  outcome varchar(20),
  checked boolean,
  value_text varchar(2000),
  evidence_attachment_id bigint,
  responded_at datetime(6) NOT NULL,
  CONSTRAINT fk_checklist_event_job FOREIGN KEY (job_checklist_id) REFERENCES job_checklists(id),
  CONSTRAINT fk_checklist_event_item FOREIGN KEY (item_id) REFERENCES checklist_items(id),
  CONSTRAINT fk_checklist_event_tech FOREIGN KEY (technician_profile_id) REFERENCES technician_profiles(id),
  CONSTRAINT fk_checklist_event_photo FOREIGN KEY (evidence_attachment_id) REFERENCES service_request_attachments(id),
  CONSTRAINT ck_checklist_event_outcome CHECK (outcome IS NULL OR outcome IN ('PASS','FAIL','NOT_APPLICABLE'))
);
CREATE INDEX idx_checklist_event_job_id ON checklist_response_events(job_checklist_id, id);
