CREATE TABLE whatsapp_booking_sessions (
 phone VARCHAR(15) PRIMARY KEY,
 step VARCHAR(16) NOT NULL,
 customer_name VARCHAR(120) NULL,
 building VARCHAR(160) NULL,
 service_type VARCHAR(80) NULL,
 details VARCHAR(2000) NULL,
 updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
);

CREATE TABLE whatsapp_inbound_messages (
 message_id VARCHAR(255) PRIMARY KEY,
 received_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
);

CREATE TABLE whatsapp_booking_invitations (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 phone VARCHAR(15) NOT NULL,
 provider_message_id VARCHAR(255) NOT NULL,
 created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
);
