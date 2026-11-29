CREATE TABLE notification_push_devices (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    recipient_user_id BIGINT NOT NULL,
    expo_token VARCHAR(255) NOT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    CONSTRAINT fk_notification_push_device_user FOREIGN KEY (recipient_user_id) REFERENCES users(id) ON DELETE CASCADE,
    CONSTRAINT ux_notification_push_device_token UNIQUE (expo_token)
);
CREATE INDEX idx_notification_push_device_user ON notification_push_devices(recipient_user_id);
ALTER TABLE notifications ADD COLUMN push_processed_at DATETIME(6) NULL;
UPDATE notifications SET push_processed_at = CURRENT_TIMESTAMP(6);
