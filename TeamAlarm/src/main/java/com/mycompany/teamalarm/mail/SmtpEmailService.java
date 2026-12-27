package com.mycompany.teamalarm.mail;

import com.mycompany.teamalarm.config.DatabaseConfig;
import com.mycompany.teamalarm.model.AlarmFiring;
import com.mycompany.teamalarm.model.EventReminder;
import com.mycompany.teamalarm.model.Task;
import com.mycompany.teamalarm.model.TaskReminder;
import com.mycompany.teamalarm.model.User;
import java.io.UnsupportedEncodingException;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.mail.Authenticator;
import javax.mail.Message;
import javax.mail.MessagingException;
import javax.mail.PasswordAuthentication;
import javax.mail.Session;
import javax.mail.Transport;
import javax.mail.internet.InternetAddress;
import javax.mail.internet.MimeMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Dịch vụ gửi Email nhắc nhở qua SMTP STARTTLS (javax.mail), chạy bất đồng bộ trên Java 25 Virtual Threads.
 * Tự động bỏ qua an toàn khi mail.enabled=false hoặc chưa cấu hình tài khoản SMTP.
 */
public class SmtpEmailService implements EmailSender {

    private static final Logger LOG = LoggerFactory.getLogger(SmtpEmailService.class);
    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter DISPLAY_FMT = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

    private final DatabaseConfig config;
    private final ExecutorService mailExecutor;

    public SmtpEmailService(DatabaseConfig config) {
        this.config = config;
        this.mailExecutor = Executors.newVirtualThreadPerTaskExecutor();
    }

    public boolean isConfigured() {
        return config.isMailEnabled()
                && config.getMailSmtpUser() != null && !config.getMailSmtpUser().isBlank()
                && config.getMailSmtpPassword() != null && !config.getMailSmtpPassword().isBlank();
    }

    @Override
    public boolean isMailConfigured() {
        return isConfigured();
    }

    @Override
    public void sendReminderAsync(EventReminder reminder, List<User> recipients) {
        if (reminder == null || recipients == null || recipients.isEmpty()) {
            return;
        }
        if (!isConfigured()) {
            LOG.debug("SmtpEmailService đang tắt hoặc chưa cấu hình SMTP -> bỏ qua gửi email cho eventId={}.",
                    reminder.getEventId());
            return;
        }

        List<User> recipientsCopy = List.copyOf(recipients);
        mailExecutor.submit(() -> sendBatchInternal(reminder, recipientsCopy));
    }

    @Override
    public void sendAlarmPingAsync(AlarmFiring firing, User actor, User recipient) {
        if (firing == null || actor == null || recipient == null
                || recipient.getEmail() == null || recipient.getEmail().isBlank()) {
            return;
        }
        if (!isConfigured()) {
            LOG.debug("SmtpEmailService đang tắt hoặc chưa cấu hình SMTP -> bỏ qua gửi email Ping tới {}.",
                    recipient.getEmail());
            return;
        }
        mailExecutor.submit(() -> sendPingInternal(firing, actor, recipient));
    }

    @Override
    public void sendTaskReminderAsync(TaskReminder reminder, List<User> recipients) {
        if (reminder == null || recipients == null || recipients.isEmpty() || !isConfigured()) {
            return;
        }
        List<User> copy = List.copyOf(recipients);
        String subject = "[TeamAlarm] Nhắc hạn công việc: " + nullSafe(reminder.getTaskTitle(), "Công việc");
        String dueStr = reminder.getTaskDueAt() != null
                ? reminder.getTaskDueAt().atZoneSameInstant(VN_ZONE).format(DISPLAY_FMT)
                : "Chưa đặt hạn";
        String body = "Công việc \"" + nullSafe(reminder.getTaskTitle(), "Công việc") + "\" sẽ đến hạn lúc " + dueStr + ".";
        mailExecutor.submit(() -> sendSimpleBatchInternal(copy, subject, body));
    }

    @Override
    public void sendTaskOverdueAsync(Task task, List<User> recipients) {
        if (task == null || recipients == null || recipients.isEmpty() || !isConfigured()) {
            return;
        }
        List<User> copy = List.copyOf(recipients);
        String subject = "[TeamAlarm - QUÁ HẠN] " + nullSafe(task.getTitle(), "Công việc");
        String body = "Công việc \"" + nullSafe(task.getTitle(), "Công việc") + "\" đã quá hạn. Vui lòng kiểm tra và cập nhật tiến độ.";
        mailExecutor.submit(() -> sendSimpleBatchInternal(copy, subject, body));
    }

    @Override
    public void sendTaskPingAsync(Task task, User actor, User recipient) {
        if (task == null || actor == null || recipient == null
                || recipient.getEmail() == null || recipient.getEmail().isBlank()
                || !isConfigured()) {
            return;
        }
        String actorName = nullSafe(actor.getFullName(), actor.getUsername());
        String subject = "[TeamAlarm - Nhắc tiến độ] " + actorName + ": " + nullSafe(task.getTitle(), "Công việc");
        String body = actorName + " vừa thúc tiến độ công việc \"" + nullSafe(task.getTitle(), "Công việc") + "\".";
        mailExecutor.submit(() -> sendSimpleBatchInternal(List.of(recipient), subject, body));
    }

    @Override
    public void sendPasswordResetOtpAsync(User recipient, String otpCode, int ttlMinutes) {
        if (recipient == null || recipient.getEmail() == null || recipient.getEmail().isBlank()
                || otpCode == null || otpCode.isBlank()) {
            return;
        }
        if (!isConfigured()) {
            LOG.debug("SmtpEmailService đang tắt hoặc chưa cấu hình SMTP -> bỏ qua gửi OTP tới {}.",
                    recipient.getEmail());
            return;
        }
        mailExecutor.submit(() -> sendPasswordResetOtpInternal(recipient, otpCode, ttlMinutes));
    }

    private void sendPasswordResetOtpInternal(User recipient, String otpCode, int ttlMinutes) {
        Session session = createSmtpSession();
        String user = config.getMailSmtpUser().trim();
        String fullName = nullSafe(recipient.getFullName(), recipient.getUsername());
        String subject = "[TeamAlarm] Mã OTP đặt lại mật khẩu: " + otpCode;
        try {
            MimeMessage msg = new MimeMessage(session);
            msg.setFrom(new InternetAddress(user, config.getMailFromName(), "UTF-8"));
            msg.setRecipients(Message.RecipientType.TO, InternetAddress.parse(recipient.getEmail().trim(), false));
            msg.setSubject(subject, "UTF-8");

            String html = "<div style='font-family:Arial,sans-serif;line-height:1.6;color:#1e293b;max-width:480px;'>"
                    + "<h2 style='color:#2563eb;margin-bottom:8px;'>Đặt lại mật khẩu TeamAlarm</h2>"
                    + "<p>Xin chào <b>" + escapeHtml(fullName) + "</b>,</p>"
                    + "<p>Chúng tôi nhận được yêu cầu đặt lại mật khẩu cho tài khoản <b>@"
                    + escapeHtml(recipient.getUsername()) + "</b>. Mã xác thực OTP của bạn là:</p>"
                    + "<div style='margin:20px 0;padding:16px;background:#f1f5f9;border:1px solid #cbd5e1;"
                    + "border-radius:12px;text-align:center;font-size:32px;font-weight:bold;"
                    + "letter-spacing:8px;color:#0f172a;font-family:monospace;'>"
                    + escapeHtml(otpCode) + "</div>"
                    + "<p>Mã có hiệu lực trong <b>" + ttlMinutes + " phút</b> và tối đa 5 lần nhập sai.</p>"
                    + "<p style='color:#dc2626;font-size:13px;'><b>Lưu ý:</b> Tuyệt đối không chia sẻ mã này cho bất kỳ ai. "
                    + "Nếu bạn không yêu cầu đặt lại mật khẩu, hãy bỏ qua email này.</p>"
                    + "</div>";
            msg.setContent(html, "text/html; charset=UTF-8");
            Transport.send(msg);
            LOG.info("Đã gửi email OTP đặt lại mật khẩu tới {}", recipient.getEmail());
        } catch (MessagingException | UnsupportedEncodingException e) {
            LOG.warn("Lỗi gửi email OTP đặt lại mật khẩu tới {}: {}", recipient.getEmail(), e.getMessage());
        }
    }

    private void sendSimpleBatchInternal(List<User> recipients, String subject, String bodyText) {
        Session session = createSmtpSession();
        String user = config.getMailSmtpUser().trim();
        for (User r : recipients) {
            if (r.getEmail() == null || r.getEmail().isBlank()) continue;
            try {
                MimeMessage msg = new MimeMessage(session);
                msg.setFrom(new InternetAddress(user, config.getMailFromName(), "UTF-8"));
                msg.setRecipients(Message.RecipientType.TO, InternetAddress.parse(r.getEmail().trim(), false));
                msg.setSubject(subject, "UTF-8");
                String safe = bodyText.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
                msg.setContent("<div style='font-family:Arial,sans-serif;line-height:1.6;color:#1e293b;'><p>"
                        + safe + "</p></div>", "text/html; charset=UTF-8");
                Transport.send(msg);
            } catch (MessagingException | UnsupportedEncodingException e) {
                LOG.warn("Gửi email task tới {} thất bại: {}", r.getEmail(), e.getMessage());
            }
        }
    }

    private Session createSmtpSession() {
        Properties props = new Properties();
        props.put("mail.smtp.auth", "true");
        props.put("mail.smtp.starttls.enable", "true");
        props.put("mail.smtp.host", config.getMailSmtpHost());
        props.put("mail.smtp.port", String.valueOf(config.getMailSmtpPort()));
        props.put("mail.smtp.ssl.trust", config.getMailSmtpHost());
        props.put("mail.smtp.connectiontimeout", "8000");
        props.put("mail.smtp.timeout", "8000");

        String user = config.getMailSmtpUser().trim();
        String password = config.getMailSmtpPassword().replace(" ", "").trim();
        return Session.getInstance(props, new Authenticator() {
            @Override
            protected PasswordAuthentication getPasswordAuthentication() {
                return new PasswordAuthentication(user, password);
            }
        });
    }

    private void sendPingInternal(AlarmFiring firing, User actor, User recipient) {
        Session session = createSmtpSession();
        String user = config.getMailSmtpUser().trim();
        String title = nullSafe(firing.getEventTitle(), "Sự kiện");
        String actorName = nullSafe(actor.getFullName(), actor.getUsername());
        String subject = String.format("[TeamAlarm - Nhắc khẩn] %s đang chờ bạn: %s", actorName, title);
        String startStr = firing.getOccurrenceStart() != null
                ? firing.getOccurrenceStart().atZoneSameInstant(VN_ZONE).format(DISPLAY_FMT)
                : "";
        String endStr = firing.getOccurrenceEnd() != null
                ? firing.getOccurrenceEnd().atZoneSameInstant(VN_ZONE).format(DISPLAY_FMT)
                : "";
        String groupLabel = nullSafe(firing.getGroupName(), "Nhóm");
        String location = nullSafe(firing.getEventLocation(), "Không có");

        try {
            MimeMessage msg = new MimeMessage(session);
            msg.setFrom(new InternetAddress(user, config.getMailFromName(), "UTF-8"));
            msg.setRecipients(Message.RecipientType.TO, InternetAddress.parse(recipient.getEmail().trim(), false));
            msg.setSubject(subject, "UTF-8");

            String html = "<div style='font-family:Arial,sans-serif;line-height:1.6;color:#1e293b;'>"
                    + "<h2 style='color:#dc2626;margin-bottom:8px;'>⚡ Nhắc khẩn từ " + escapeHtml(actorName) + "</h2>"
                    + "<p>Xin chào <b>" + escapeHtml(recipient.getFullName()) + "</b>,</p>"
                    + "<p><b>" + escapeHtml(actorName) + "</b> vừa nhắc bạn xác nhận sẵn sàng cho lịch nhóm <b>"
                    + escapeHtml(title) + "</b> (" + escapeHtml(groupLabel) + ").</p>"
                    + "<table style='border-collapse:collapse;margin:12px 0;'>"
                    + "<tr><td style='padding:4px 12px 4px 0;font-weight:bold;'>Thời gian:</td><td>"
                    + escapeHtml(startStr) + " – " + escapeHtml(endStr) + " (GMT+7)</td></tr>"
                    + "<tr><td style='padding:4px 12px 4px 0;font-weight:bold;'>Địa điểm:</td><td>"
                    + escapeHtml(location) + "</td></tr>"
                    + "</table>"
                    + "<p style='color:#64748b;font-size:12px;'>Vui lòng mở TeamAlarm và bấm Đã sẵn sàng.</p>"
                    + "</div>";
            msg.setContent(html, "text/html; charset=UTF-8");
            Transport.send(msg);
            LOG.info("Đã gửi email nhắc khẩn firingId={} tới {}", firing.getId(), recipient.getEmail());
        } catch (MessagingException | UnsupportedEncodingException e) {
            LOG.warn("Lỗi gửi email nhắc khẩn firingId={} tới {}: {}",
                    firing.getId(), recipient.getEmail(), e.getMessage());
        }
    }

    private void sendBatchInternal(EventReminder reminder, List<User> recipients) {
        Properties props = new Properties();
        props.put("mail.smtp.auth", "true");
        props.put("mail.smtp.starttls.enable", "true");
        props.put("mail.smtp.host", config.getMailSmtpHost());
        props.put("mail.smtp.port", String.valueOf(config.getMailSmtpPort()));
        props.put("mail.smtp.ssl.trust", config.getMailSmtpHost());
        props.put("mail.smtp.connectiontimeout", "8000");
        props.put("mail.smtp.timeout", "8000");

        String user = config.getMailSmtpUser().trim();
        String password = config.getMailSmtpPassword().replace(" ", "").trim();
        Session session = Session.getInstance(props, new Authenticator() {
            @Override
            protected PasswordAuthentication getPasswordAuthentication() {
                return new PasswordAuthentication(user, password);
            }
        });

        String subject = String.format("[TeamAlarm - Nhắc trước %d phút] %s",
                reminder.getRemindBeforeMinutes(),
                nullSafe(reminder.getEventTitle(), "Sự kiện"));
        String startStr = reminder.getEventStartTime() != null
                ? reminder.getEventStartTime().atZoneSameInstant(VN_ZONE).format(DISPLAY_FMT)
                : "";
        String endStr = reminder.getEventEndTime() != null
                ? reminder.getEventEndTime().atZoneSameInstant(VN_ZONE).format(DISPLAY_FMT)
                : "";
        String scopeLabel = reminder.getGroupId() == null
                ? "Lịch cá nhân"
                : ("Nhóm: " + nullSafe(reminder.getGroupName(), "#" + reminder.getGroupId()));
        String location = nullSafe(reminder.getEventLocation(), "Không có");
        String description = nullSafe(reminder.getEventDescription(), "Không có mô tả");

        for (User recipient : recipients) {
            if (recipient.getEmail() == null || recipient.getEmail().isBlank()) {
                continue;
            }
            try {
                MimeMessage msg = new MimeMessage(session);
                msg.setFrom(new InternetAddress(user, config.getMailFromName(), "UTF-8"));
                msg.setRecipients(Message.RecipientType.TO, InternetAddress.parse(recipient.getEmail().trim(), false));
                msg.setSubject(subject, "UTF-8");

                String html = buildHtmlBody(
                        recipient.getFullName(),
                        reminder.getEventTitle(),
                        reminder.getRemindBeforeMinutes(),
                        scopeLabel,
                        startStr,
                        endStr,
                        location,
                        description);
                msg.setContent(html, "text/html; charset=UTF-8");
                Transport.send(msg);
                LOG.info("Đã gửi email nhắc nhở eventId={} tới {}", reminder.getEventId(), recipient.getEmail());
            } catch (MessagingException | UnsupportedEncodingException e) {
                LOG.warn("Lỗi gửi email nhắc nhở eventId={} tới {}: {}",
                        reminder.getEventId(), recipient.getEmail(), e.getMessage());
            }
        }
    }

    @Override
    public void shutdown() {
        mailExecutor.shutdown();
        try {
            if (!mailExecutor.awaitTermination(2, TimeUnit.SECONDS)) {
                mailExecutor.shutdownNow();
            }
        } catch (InterruptedException e) {
            mailExecutor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    private static String buildHtmlBody(
            String fullName,
            String title,
            int minutesBefore,
            String scopeLabel,
            String startStr,
            String endStr,
            String location,
            String description) {
        return "<div style='font-family:Arial,sans-serif;line-height:1.6;color:#1e293b;'>"
                + "<h2 style='color:#2563eb;margin-bottom:8px;'>Nhắc lịch: " + escapeHtml(title) + "</h2>"
                + "<p>Xin chào <b>" + escapeHtml(fullName) + "</b>,</p>"
                + "<p>Sự kiện của bạn sẽ bắt đầu sau khoảng <b>" + minutesBefore + " phút</b>:</p>"
                + "<table style='border-collapse:collapse;margin:12px 0;'>"
                + "<tr><td style='padding:4px 12px 4px 0;font-weight:bold;'>Phạm vi:</td><td>" + escapeHtml(scopeLabel) + "</td></tr>"
                + "<tr><td style='padding:4px 12px 4px 0;font-weight:bold;'>Bắt đầu:</td><td>" + escapeHtml(startStr) + " (GMT+7)</td></tr>"
                + "<tr><td style='padding:4px 12px 4px 0;font-weight:bold;'>Kết thúc:</td><td>" + escapeHtml(endStr) + " (GMT+7)</td></tr>"
                + "<tr><td style='padding:4px 12px 4px 0;font-weight:bold;'>Địa điểm:</td><td>" + escapeHtml(location) + "</td></tr>"
                + "<tr><td style='padding:4px 12px 4px 0;font-weight:bold;'>Nội dung:</td><td>" + escapeHtml(description) + "</td></tr>"
                + "</table>"
                + "<p style='color:#64748b;font-size:12px;'>Vui lòng mở TeamAlarm để cập nhật trạng thái tham gia (RSVP).</p>"
                + "</div>";
    }

    private static String nullSafe(String s, String fallback) {
        return (s == null || s.isBlank()) ? fallback : s.trim();
    }

    private static String escapeHtml(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }
}
