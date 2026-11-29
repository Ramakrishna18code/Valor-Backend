package com.valor.notifications;

import com.valor.assets.AssetRecord;
import com.valor.auth.User;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "notification_push_devices")
@Getter @Setter
class NotificationPushDevice extends AssetRecord {
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "recipient_user_id", nullable = false)
    private User recipient;
    @Column(name = "expo_token", nullable = false, length = 255, unique = true)
    private String expoToken;
}
