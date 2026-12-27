package com.mycompany.teamalarm.service;

import com.mycompany.teamalarm.dao.EventDao;
import com.mycompany.teamalarm.dao.EventReminderDao;
import com.mycompany.teamalarm.dao.GroupDao;
import com.mycompany.teamalarm.dao.UserCalendarFeedDao;
import com.mycompany.teamalarm.dao.UserDao;
import com.mycompany.teamalarm.db.DatabaseManager;
import com.mycompany.teamalarm.model.Event;
import com.mycompany.teamalarm.model.EventReminder;
import com.mycompany.teamalarm.model.EventStatus;
import com.mycompany.teamalarm.model.Group;
import com.mycompany.teamalarm.model.GroupMember;
import com.mycompany.teamalarm.model.ReminderChannel;
import com.mycompany.teamalarm.model.User;
import com.mycompany.teamalarm.model.UserCalendarFeed;
import com.mycompany.teamalarm.model.UserStatus;
import com.mycompany.teamalarm.recurrence.RecurrenceRule;
import com.mycompany.teamalarm.util.IcsCodec;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Nghiệp vụ Xuất/Nhập lịch chuẩn iCalendar (.ics - RFC 5545) và quản lý Secret iCal Feed URL.
 */
public class CalendarIcsService {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Base64.Encoder B64_URL = Base64.getUrlEncoder().withoutPadding();

    private final DatabaseManager db;
    private final EventDao eventDao;
    private final EventReminderDao reminderDao;
    private final GroupDao groupDao;
    private final UserDao userDao;
    private final UserCalendarFeedDao feedDao;
    private final PermissionGuard permissionGuard;
    private final EventService eventService;

    public CalendarIcsService(
            DatabaseManager db,
            EventDao eventDao,
            EventReminderDao reminderDao,
            GroupDao groupDao,
            UserDao userDao,
            UserCalendarFeedDao feedDao,
            PermissionGuard permissionGuard,
            EventService eventService) {
        this.db = db;
        this.eventDao = eventDao;
        this.reminderDao = reminderDao;
        this.groupDao = groupDao;
        this.userDao = userDao;
        this.feedDao = feedDao;
        this.permissionGuard = permissionGuard;
        this.eventService = eventService;
    }

    public record ExportResult(String filename, String icsContent) {
    }

    public record FeedSettingsResponse(
            boolean exists,
            boolean enabled,
            boolean includePersonal,
            boolean includeGroups,
            String feedPath,
            OffsetDateTime rotatedAt) {
    }

    public record ImportPreviewItem(
            String uid,
            String title,
            String description,
            String location,
            String startTime,
            String endTime,
            String recurrenceRule,
            List<Integer> reminders,
            boolean duplicate,
            List<String> warnings,
            String meetingUrl) {
        public ImportPreviewItem(
                String uid,
                String title,
                String description,
                String location,
                String startTime,
                String endTime,
                String recurrenceRule,
                List<Integer> reminders,
                boolean duplicate,
                List<String> warnings) {
            this(uid, title, description, location, startTime, endTime, recurrenceRule, reminders,
                    duplicate, warnings, null);
        }
    }

    public record ImportPreviewResult(
            Long targetGroupId,
            List<ImportPreviewItem> items,
            List<String> warnings) {
    }

    public record ImportCommitItem(
            String title,
            String description,
            String location,
            String startTime,
            String endTime,
            String recurrenceRule,
            List<Integer> reminders,
            String meetingUrl) {
        public ImportCommitItem(
                String title,
                String description,
                String location,
                String startTime,
                String endTime,
                String recurrenceRule,
                List<Integer> reminders) {
            this(title, description, location, startTime, endTime, recurrenceRule, reminders, null);
        }
    }

    public record CommitImportResult(
            int importedCount,
            int skippedCount,
            List<Long> createdEventIds,
            List<String> errors) {
    }

    public ExportResult exportEvents(
            Long actorId,
            String scopeRaw,
            Long groupId,
            Long eventId,
            OffsetDateTime from,
            OffsetDateTime to) {
        if (eventId != null) {
            Event ev = eventService.getEventDetail(actorId, eventId);
            try (Connection conn = db.getConnection()) {
                List<IcsCodec.ExportEventItem> items = buildExportItems(conn, List.of(ev));
                String safeSlug = sanitizeFilename(ev.getTitle());
                return new ExportResult(safeSlug + ".ics", IcsCodec.exportCalendar("TeamAlarm - " + ev.getTitle(), items));
            } catch (SQLException e) {
                throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi xuất lịch", e);
            }
        }

        String scope = (scopeRaw == null || scopeRaw.isBlank()) ? "ALL" : scopeRaw.trim().toUpperCase(Locale.ROOT);
        OffsetDateTime rangeStart = (from != null) ? from : OffsetDateTime.now().minusDays(90);
        OffsetDateTime rangeEnd = (to != null) ? to : OffsetDateTime.now().plusDays(365);
        if (!rangeEnd.isAfter(rangeStart)) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Khoảng thời gian xuất lịch không hợp lệ");
        }

        try (Connection conn = db.getConnection()) {
            List<Event> events;
            String calName;
            String filename;
            if ("GROUP".equals(scope) && groupId != null) {
                permissionGuard.requireGroupMember(conn, groupId, actorId);
                Group g = groupDao.findById(conn, groupId)
                        .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy nhóm"));
                events = eventDao.findGroupEvents(conn, groupId, actorId, rangeStart, rangeEnd, false);
                calName = "TeamAlarm - " + g.getName();
                filename = "teamalarm-" + sanitizeFilename(g.getName()) + ".ics";
            } else if ("PERSONAL".equals(scope)) {
                events = eventDao.findPersonalEvents(conn, actorId, rangeStart, rangeEnd, false);
                calName = "TeamAlarm - Lịch cá nhân";
                filename = "teamalarm-personal.ics";
            } else {
                events = eventDao.findUnifiedCalendarForUser(conn, actorId, rangeStart, rangeEnd, false);
                calName = "TeamAlarm - Tất cả lịch";
                filename = "teamalarm-all.ics";
            }
            List<IcsCodec.ExportEventItem> items = buildExportItems(conn, events);
            return new ExportResult(filename, IcsCodec.exportCalendar(calName, items));
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi xuất tệp .ics", e);
        }
    }

    public String exportByFeedToken(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            throw new ServiceException(ErrorCode.NOT_FOUND, "Feed không tồn tại");
        }
        String token = rawToken.trim();
        if (token.toLowerCase(Locale.ROOT).endsWith(".ics")) {
            token = token.substring(0, token.length() - 4);
        }
        if (token.length() < 20) {
            throw new ServiceException(ErrorCode.NOT_FOUND, "Feed không tồn tại");
        }
        try (Connection conn = db.getConnection()) {
            UserCalendarFeed feed = feedDao.findByToken(conn, token)
                    .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Liên kết đồng bộ lịch không tồn tại hoặc đã bị thu hồi"));
            if (!feed.isEnabled()) {
                throw new ServiceException(ErrorCode.NOT_FOUND, "Liên kết đồng bộ lịch đang tạm tắt");
            }
            User owner = userDao.findById(conn, feed.getUserId())
                    .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Tài khoản không còn tồn tại"));
            if (owner.getStatus() != UserStatus.ACTIVE) {
                throw new ServiceException(ErrorCode.NOT_FOUND, "Tài khoản không còn hoạt động");
            }

            OffsetDateTime start = OffsetDateTime.now().minusDays(90);
            OffsetDateTime end = OffsetDateTime.now().plusDays(365);
            List<Event> raw = eventDao.findUnifiedCalendarForUser(conn, owner.getId(), start, end, false);
            List<Event> filtered = raw.stream()
                    .filter(e -> (e.getGroupId() == null && feed.isIncludePersonal())
                            || (e.getGroupId() != null && feed.isIncludeGroups()))
                    .toList();

            List<IcsCodec.ExportEventItem> items = buildExportItems(conn, filtered);
            return IcsCodec.exportCalendar("TeamAlarm - " + owner.getFullName(), items);
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi xuất lịch feed", e);
        }
    }

    public FeedSettingsResponse getFeedSettings(Long actorId) {
        try {
            return feedDao.findByUserId(actorId)
                    .map(CalendarIcsService::toFeedResponse)
                    .orElse(new FeedSettingsResponse(false, false, true, true, null, null));
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi tải cấu hình feed", e);
        }
    }

    public FeedSettingsResponse rotateFeedToken(Long actorId, Boolean includePersonal, Boolean includeGroups) {
        try {
            UserCalendarFeed saved = db.inTransaction(conn -> {
                Optional<UserCalendarFeed> existing = feedDao.findByUserId(conn, actorId);
                boolean incP = (includePersonal != null) ? includePersonal : existing.map(UserCalendarFeed::isIncludePersonal).orElse(true);
                boolean incG = (includeGroups != null) ? includeGroups : existing.map(UserCalendarFeed::isIncludeGroups).orElse(true);
                if (!incP && !incG) {
                    incP = true;
                }
                byte[] buf = new byte[36];
                RANDOM.nextBytes(buf);
                String token = B64_URL.encodeToString(buf);
                return feedDao.upsertToken(conn, actorId, token, incP, incG);
            });
            return toFeedResponse(saved);
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi tạo/đổi link feed", e);
        }
    }

    public FeedSettingsResponse updateFeedSettings(Long actorId, boolean enabled, boolean includePersonal, boolean includeGroups) {
        try {
            UserCalendarFeed updated = db.inTransaction(conn ->
                    feedDao.updateSettings(conn, actorId, enabled, includePersonal, includeGroups)
                            .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Bạn chưa tạo link đồng bộ lịch")));
            return toFeedResponse(updated);
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi cập nhật feed", e);
        }
    }

    public void revokeFeed(Long actorId) {
        try {
            db.inTransaction(conn -> {
                feedDao.deleteByUserId(conn, actorId);
                return null;
            });
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi thu hồi link feed", e);
        }
    }

    public ImportPreviewResult previewImport(Long actorId, byte[] rawBytes, Long targetGroupId, String timezone) {
        ZoneId zone = RecurrenceRule.resolveZone(timezone);
        IcsCodec.ParseResult parsed = IcsCodec.parseIcs(rawBytes, zone);

        try (Connection conn = db.getConnection()) {
            if (targetGroupId != null) {
                GroupMember member = permissionGuard.requireGroupMember(conn, targetGroupId, actorId);
                if (!member.isCanCreateEvent()) {
                    throw new ServiceException(ErrorCode.FORBIDDEN, "Bạn không có quyền tạo lịch trong nhóm này");
                }
            }

            Set<String> existingKeys = new HashSet<>();
            if (!parsed.events().isEmpty()) {
                OffsetDateTime minStart = parsed.events().stream()
                        .map(IcsCodec.ParsedIcsEvent::startTime)
                        .min(OffsetDateTime::compareTo).orElse(OffsetDateTime.now()).minusDays(1);
                OffsetDateTime maxEnd = parsed.events().stream()
                        .map(IcsCodec.ParsedIcsEvent::endTime)
                        .max(OffsetDateTime::compareTo).orElse(OffsetDateTime.now()).plusDays(1);

                List<Event> existing = (targetGroupId != null)
                        ? eventDao.findGroupEvents(conn, targetGroupId, actorId, minStart, maxEnd, false)
                        : eventDao.findPersonalEvents(conn, actorId, minStart, maxEnd, false);
                for (Event ev : existing) {
                    existingKeys.add(dupKey(ev.getTitle(), ev.getStartTime(), ev.getEndTime()));
                }
            }

            List<ImportPreviewItem> items = parsed.events().stream().map(e -> new ImportPreviewItem(
                    e.uid(),
                    e.title(),
                    e.description(),
                    e.location(),
                    e.startTime().toString(),
                    e.endTime().toString(),
                    e.recurrenceRule(),
                    e.remindBeforeMinutesList(),
                    existingKeys.contains(dupKey(e.title(), e.startTime(), e.endTime())),
                    e.warnings(),
                    e.meetingUrl()
            )).toList();

            return new ImportPreviewResult(targetGroupId, items, parsed.warnings());
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi phân tích tệp .ics", e);
        }
    }

    public CommitImportResult commitImport(Long actorId, Long targetGroupId, List<ImportCommitItem> items) {
        if (items == null || items.isEmpty()) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Không có sự kiện nào được chọn để nhập");
        }
        if (items.size() > IcsCodec.MAX_IMPORT_EVENTS) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR,
                    "Mỗi lần chỉ nhập tối đa " + IcsCodec.MAX_IMPORT_EVENTS + " sự kiện");
        }
        if (targetGroupId != null) {
            try (Connection conn = db.getConnection()) {
                GroupMember member = permissionGuard.requireGroupMember(conn, targetGroupId, actorId);
                if (!member.isCanCreateEvent()) {
                    throw new ServiceException(ErrorCode.FORBIDDEN, "Bạn không có quyền tạo lịch trong nhóm này");
                }
            } catch (SQLException e) {
                throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi kiểm tra quyền nhóm", e);
            }
        }

        int imported = 0;
        int skipped = 0;
        List<Long> createdIds = new ArrayList<>();
        List<String> errors = new ArrayList<>();

        for (ImportCommitItem item : items) {
            if (item == null || item.title() == null || item.title().isBlank()
                    || item.startTime() == null || item.endTime() == null) {
                skipped++;
                continue;
            }
            try {
                OffsetDateTime start = OffsetDateTime.parse(item.startTime().trim());
                OffsetDateTime end = OffsetDateTime.parse(item.endTime().trim());
                List<EventReminderDao.ReminderSlot> reminders = new ArrayList<>();
                if (item.reminders() != null) {
                    for (Integer mins : item.reminders()) {
                        if (mins != null && mins >= 0 && mins <= 43_200) {
                            reminders.add(new EventReminderDao.ReminderSlot(mins, ReminderChannel.WEBSOCKET));
                        }
                    }
                }
                Event created = eventService.createEvent(actorId, new EventService.CreateEventRequest(
                        targetGroupId,
                        item.title().trim(),
                        item.description(),
                        item.location(),
                        targetGroupId != null ? "#2563EB" : "#10B981",
                        start,
                        end,
                        reminders.isEmpty() ? List.of(new EventReminderDao.ReminderSlot(15, ReminderChannel.WEBSOCKET)) : reminders,
                        item.recurrenceRule(),
                        "Asia/Ho_Chi_Minh",
                        com.mycompany.teamalarm.util.MeetingUrlValidator.tryNormalizeOrNull(item.meetingUrl())
                ));
                imported++;
                createdIds.add(created.getId());
            } catch (RuntimeException ex) {
                skipped++;
                errors.add("Không thể nhập \"" + item.title() + "\": " + ex.getMessage());
            }
        }
        return new CommitImportResult(imported, skipped, createdIds, errors);
    }

    private List<IcsCodec.ExportEventItem> buildExportItems(Connection conn, List<Event> events) throws SQLException {
        Map<Long, List<OffsetDateTime>> exdatesByMaster = new HashMap<>();
        for (Event e : events) {
            if (e.getParentEventId() != null && e.getStatus() == EventStatus.CANCELLED && e.getRecurrenceInstanceStart() != null) {
                exdatesByMaster.computeIfAbsent(e.getParentEventId(), k -> new ArrayList<>())
                        .add(e.getRecurrenceInstanceStart());
            }
        }

        List<IcsCodec.ExportEventItem> out = new ArrayList<>();
        for (Event e : events) {
            if (e.getParentEventId() != null && e.getStatus() == EventStatus.CANCELLED) {
                continue;
            }
            List<EventReminder> rems = reminderDao.findByEventId(conn, e.getId());
            List<Integer> minsList = rems.stream().map(EventReminder::getRemindBeforeMinutes).distinct().toList();
            out.add(new IcsCodec.ExportEventItem(
                    "teamalarm-event-" + e.getId() + "@teamalarm.local",
                    e.getTitle(),
                    e.getDescription(),
                    e.getLocation(),
                    e.getStartTime(),
                    e.getEndTime(),
                    e.getStatus() == EventStatus.CANCELLED,
                    e.getRecurrenceRule(),
                    exdatesByMaster.getOrDefault(e.getId(), List.of()),
                    minsList,
                    e.getMeetingUrl()
            ));
        }
        return out;
    }

    private static FeedSettingsResponse toFeedResponse(UserCalendarFeed f) {
        return new FeedSettingsResponse(
                true,
                f.isEnabled(),
                f.isIncludePersonal(),
                f.isIncludeGroups(),
                "/api/calendar/feed/" + f.getFeedToken() + ".ics",
                f.getRotatedAt());
    }

    private static String dupKey(String title, OffsetDateTime start, OffsetDateTime end) {
        String normTitle = (title == null ? "" : title.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " "));
        long s = (start != null) ? start.toInstant().getEpochSecond() : 0L;
        long e = (end != null) ? end.toInstant().getEpochSecond() : 0L;
        return normTitle + "|" + s + "|" + e;
    }

    private static String sanitizeFilename(String raw) {
        if (raw == null || raw.isBlank()) {
            return "teamalarm-event";
        }
        String cleaned = raw.trim().toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9\\-_]+", "-")
                .replaceAll("^-+|-+$", "");
        return cleaned.isEmpty() ? "teamalarm-event" : cleaned.substring(0, Math.min(48, cleaned.length()));
    }
}
