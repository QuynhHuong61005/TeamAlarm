package com.mycompany.teamalarm.realtime;

import com.mycompany.teamalarm.model.Event;
import com.mycompany.teamalarm.model.EventReminder;
import com.mycompany.teamalarm.model.Notification;
import java.util.List;
import java.util.Set;

/**
 * Cài đặt rỗng mặc định cho {@link RealtimePublisher} (dùng ở Giai đoạn 3 và khi chạy test độc lập).
 */
public class NoOpRealtimePublisher implements RealtimePublisher {

    public static final NoOpRealtimePublisher INSTANCE = new NoOpRealtimePublisher();

    @Override
    public void onNotificationsCreated(List<Notification> notifications) {
        // Không làm gì
    }

    @Override
    public void onEventChanged(String changeType, Event event, Set<Long> targetUserIds) {
        // Không làm gì
    }

    @Override
    public void onGroupChanged(String changeType, Long groupId, Set<Long> targetUserIds) {
        // Không làm gì
    }

    @Override
    public void onReminderTriggered(EventReminder reminder, Set<Long> targetUserIds) {
        // Không làm gì
    }
}
