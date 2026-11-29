-- Reminder notifications created before request references were normalized keep the old
-- UUID in their stored message. Replace only the leading legacy reference.
UPDATE notifications
SET message = (
    SELECT CONCAT(r.service_id, SUBSTRING(notifications.message, CHAR_LENGTH(r.legacy_service_id) + 1))
    FROM service_reminder_alerts a
    JOIN service_requests r ON a.source_type = 'SERVICE_REQUEST' AND a.source_id = r.id
    WHERE a.notification_id = notifications.id
      AND r.legacy_service_id IS NOT NULL
      AND notifications.message LIKE CONCAT(r.legacy_service_id, ' for %')
    LIMIT 1
)
WHERE EXISTS (
    SELECT 1
    FROM service_reminder_alerts a
    JOIN service_requests r ON a.source_type = 'SERVICE_REQUEST' AND a.source_id = r.id
    WHERE a.notification_id = notifications.id
      AND r.legacy_service_id IS NOT NULL
      AND notifications.message LIKE CONCAT(r.legacy_service_id, ' for %')
);
