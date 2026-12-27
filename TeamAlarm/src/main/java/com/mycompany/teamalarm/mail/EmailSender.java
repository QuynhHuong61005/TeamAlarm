package com.mycompany.teamalarm.mail;

import com.mycompany.teamalarm.model.AlarmFiring;
import com.mycompany.teamalarm.model.EventReminder;
import com.mycompany.teamalarm.model.Task;
import com.mycompany.teamalarm.model.TaskReminder;
import com.mycompany.teamalarm.model.User;
import java.util.List;

/**
 * Cổng gửi Email nhắc nhở bất đồng bộ (dễ thay thế bằng bản mock khi chạy JUnit 5).
 */
public interface EmailSender {

    void sendReminderAsync(EventReminder reminder, List<User> recipients);

    default void sendAlarmPingAsync(AlarmFiring firing, User actor, User recipient) {
        // Mặc định không làm gì để tương thích ngược với các mock test cũ
    }

    default void sendTaskReminderAsync(TaskReminder reminder, List<User> recipients) {
    }

    default void sendTaskOverdueAsync(Task task, List<User> recipients) {
    }

    default void sendTaskPingAsync(Task task, User actor, User recipient) {
    }

    default void sendPasswordResetOtpAsync(User recipient, String otpCode, int ttlMinutes) {
    }

    default boolean isMailConfigured() {
        return false;
    }

    void shutdown();
}
