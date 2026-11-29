package com.valor.notifications;

import java.util.List;
import java.util.Optional;
import org.springframework.data.repository.Repository;

interface NotificationPushDevices extends Repository<NotificationPushDevice, Long> {
    Optional<NotificationPushDevice> findByExpoToken(String expoToken);
    List<NotificationPushDevice> findByRecipientId(Long recipientId);
    NotificationPushDevice save(NotificationPushDevice device);
    void delete(NotificationPushDevice device);
}
