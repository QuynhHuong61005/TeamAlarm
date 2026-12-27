package com.mycompany.teamalarm.service;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mycompany.teamalarm.ai.GeminiClient;
import com.mycompany.teamalarm.ai.GeminiClientException;
import com.mycompany.teamalarm.dao.EventDao;
import com.mycompany.teamalarm.dao.EventReminderDao;
import com.mycompany.teamalarm.dao.GroupDao;
import com.mycompany.teamalarm.db.DatabaseManager;
import com.mycompany.teamalarm.model.Event;
import com.mycompany.teamalarm.model.EventReminder;
import com.mycompany.teamalarm.model.EventStatus;
import com.mycompany.teamalarm.model.Group;
import com.mycompany.teamalarm.model.GroupRoleCode;
import com.mycompany.teamalarm.model.ReminderChannel;
import com.mycompany.teamalarm.model.RsvpStatus;
import com.mycompany.teamalarm.security.AiRateLimiter;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Nghiệp vụ trợ lý AI phân tích câu tiếng Việt tự nhiên thành bản nháp sự kiện (CREATE / EDIT).
 * Không bao giờ tự ghi dữ liệu vào CSDL; luôn hậu kiểm quyền, thời gian, nhắc nhở và kiểm tra trùng lịch.
 */
public class AiEventService {

    public static final int MAX_PROMPT_LENGTH = 500;
    public static final int MAX_REMINDERS = 5;
    public static final int MAX_REMIND_BEFORE_MINUTES = 43_200; // 30 ngày
    public static final int MAX_CONFLICTS = 5;
    public static final int MAX_TITLE_LENGTH = 150;
    public static final int MAX_LOCATION_LENGTH = 150;
    public static final String DEFAULT_TIMEZONE = "Asia/Ho_Chi_Minh";
    public static final String DEFAULT_COLOR = "#2563EB";
    public static final Set<String> ALLOWED_COLORS = Set.of(
            "#2563EB", "#10B981", "#7C3AED", "#EF4444", "#F59E0B", "#06B6D4", "#EC4899", "#64748B"
    );

    private static final Logger LOG = LoggerFactory.getLogger(AiEventService.class);
    private static final List<EventReminderDao.ReminderSlot> DEFAULT_REMINDERS =
            List.of(new EventReminderDao.ReminderSlot(15, ReminderChannel.WEBSOCKET));

    private final DatabaseManager db;
    private final EventDao eventDao;
    private final EventReminderDao reminderDao;
    private final GroupDao groupDao;
    private final PermissionGuard permissionGuard;
    private final AiRateLimiter rateLimiter;
    private final GeminiClient geminiClient;
    private final boolean aiEnabled;
    private final boolean mailEnabled;
    private final Clock clock;

    public AiEventService(
            DatabaseManager db,
            EventDao eventDao,
            EventReminderDao reminderDao,
            GroupDao groupDao,
            PermissionGuard permissionGuard,
            AiRateLimiter rateLimiter,
            GeminiClient geminiClient,
            boolean aiEnabled,
            boolean mailEnabled) {
        this(db, eventDao, reminderDao, groupDao, permissionGuard, rateLimiter,
                geminiClient, aiEnabled, mailEnabled, Clock.systemUTC());
    }

    public AiEventService(
            DatabaseManager db,
            EventDao eventDao,
            EventReminderDao reminderDao,
            GroupDao groupDao,
            PermissionGuard permissionGuard,
            AiRateLimiter rateLimiter,
            GeminiClient geminiClient,
            boolean aiEnabled,
            boolean mailEnabled,
            Clock clock) {
        this.db = db;
        this.eventDao = eventDao;
        this.reminderDao = reminderDao;
        this.groupDao = groupDao;
        this.permissionGuard = permissionGuard;
        this.rateLimiter = rateLimiter;
        this.geminiClient = geminiClient;
        this.aiEnabled = aiEnabled;
        this.mailEnabled = mailEnabled;
        this.clock = clock;
    }

    public enum Mode {
        CREATE,
        EDIT
    }

    public record DraftInput(
            Long groupId,
            String title,
            String description,
            String location,
            String color,
            String startTime,
            String endTime,
            List<EventReminderDao.ReminderSlot> reminders,
            String meetingUrl) {
        public DraftInput(
                Long groupId,
                String title,
                String description,
                String location,
                String color,
                String startTime,
                String endTime,
                List<EventReminderDao.ReminderSlot> reminders) {
            this(groupId, title, description, location, color, startTime, endTime, reminders, null);
        }
    }

    public record ParseEventRequest(
            String prompt,
            Mode mode,
            String timezone,
            Long eventId,
            DraftInput currentDraft) {
    }

    public record AiEventDraft(
            Long groupId,
            String groupName,
            String title,
            String description,
            String location,
            String color,
            OffsetDateTime startTime,
            OffsetDateTime endTime,
            List<EventReminderDao.ReminderSlot> reminders,
            String meetingUrl) {
        public AiEventDraft(
                Long groupId,
                String groupName,
                String title,
                String description,
                String location,
                String color,
                OffsetDateTime startTime,
                OffsetDateTime endTime,
                List<EventReminderDao.ReminderSlot> reminders) {
            this(groupId, groupName, title, description, location, color, startTime, endTime, reminders, null);
        }
    }

    public record AiConflictItem(
            Long eventId,
            String title,
            OffsetDateTime startTime,
            OffsetDateTime endTime,
            Long groupId,
            String groupName) {
    }

    public record ParseEventResult(
            AiEventDraft draft,
            List<String> warnings,
            List<AiConflictItem> conflicts) {
    }

    private record BaseDraft(
            Long groupId,
            String groupName,
            String title,
            String description,
            String location,
            String color,
            OffsetDateTime startTime,
            OffsetDateTime endTime,
            List<EventReminderDao.ReminderSlot> reminders,
            String meetingUrl) {
    }

    private record DbContext(
            Event existingEvent,
            List<EventReminderDao.ReminderSlot> existingReminders,
            List<Group> userGroups) {
    }

    public boolean isAiEnabled() {
        return aiEnabled && geminiClient != null;
    }

    public ParseEventResult parseEvent(Long actorId, ParseEventRequest req) {
        if (!isAiEnabled()) {
            throw new ServiceException(
                    ErrorCode.AI_UNAVAILABLE,
                    "Tính năng AI hiện chưa được bật trên máy chủ.");
        }
        if (actorId == null || req == null) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Yêu cầu không hợp lệ.");
        }

        String prompt = req.prompt() != null ? req.prompt().trim() : "";
        if (prompt.isEmpty()) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Vui lòng nhập nội dung lịch cần phân tích.");
        }
        if (prompt.length() > MAX_PROMPT_LENGTH) {
            throw new ServiceException(
                    ErrorCode.VALIDATION_ERROR,
                    "Nội dung lệnh AI không được vượt quá " + MAX_PROMPT_LENGTH + " ký tự.");
        }

        Mode mode = req.mode();
        if (mode == null) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Chế độ mode phải là CREATE hoặc EDIT.");
        }

        ZoneId zoneId = resolveZoneId(req.timezone());

        if (mode == Mode.EDIT && (req.eventId() == null || req.eventId() <= 0)) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Cần cung cấp eventId hợp lệ khi chỉnh sửa.");
        }

        // Kiểm tra rate limit sau bước validate cơ bản để tránh tiêu lượt oan khi payload sai
        rateLimiter.checkUser(actorId);

        DbContext dbContext = loadDbContext(actorId, mode, req.eventId());
        boolean hasBaseDraft = (mode == Mode.EDIT) || (req.currentDraft() != null);
        BaseDraft baseDraft = buildBaseDraft(mode, dbContext, req.currentDraft(), zoneId);
        ZonedDateTime nowZoned = ZonedDateTime.now(clock).withZoneSameInstant(zoneId);

        String systemInstruction = buildSystemInstruction(mode, hasBaseDraft);
        String userContent = buildUserContent(mode, prompt, nowZoned, zoneId, dbContext.userGroups(), baseDraft, hasBaseDraft);
        JsonObject schema = buildResponseSchema();

        final JsonObject aiJson;
        try {
            aiJson = geminiClient.generateStructuredJson(systemInstruction, userContent, schema);
        } catch (GeminiClientException ex) {
            LOG.warn("Lỗi gọi Gemini API cho user={} mode={}: {} ({})", actorId, mode, ex.getKind(), ex.getMessage());
            throw new ServiceException(ErrorCode.AI_UNAVAILABLE, ex.getMessage());
        }

        Set<String> warnings = new LinkedHashSet<>();
        AiEventDraft draft = mergeAndValidateDraft(
                mode, hasBaseDraft, baseDraft, dbContext, aiJson, nowZoned, zoneId, warnings);

        List<AiConflictItem> conflicts = findConflicts(
                actorId, mode, req.eventId(), draft.startTime(), draft.endTime());

        return new ParseEventResult(draft, List.copyOf(warnings), conflicts);
    }

    private DbContext loadDbContext(Long actorId, Mode mode, Long eventId) {
        try (Connection conn = db.getConnection()) {
            if (mode == Mode.EDIT) {
                Event existing = eventDao.findById(conn, eventId, actorId)
                        .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy sự kiện."));
                permissionGuard.requireCanEditEvent(conn, existing, actorId);
                if (existing.getStatus() == EventStatus.CANCELLED) {
                    throw new ServiceException(
                            ErrorCode.VALIDATION_ERROR,
                            "Không thể dùng AI chỉnh sửa sự kiện đã bị hủy.");
                }
                List<EventReminder> dbReminders = reminderDao.findByEventId(conn, eventId);
                List<EventReminderDao.ReminderSlot> slots = new ArrayList<>();
                for (EventReminder r : dbReminders) {
                    slots.add(new EventReminderDao.ReminderSlot(
                            r.getRemindBeforeMinutes(),
                            r.getChannel() != null ? r.getChannel() : ReminderChannel.WEBSOCKET));
                }
                return new DbContext(existing, slots, List.of());
            } else {
                List<Group> groups = groupDao.findGroupsByUserId(conn, actorId);
                return new DbContext(null, List.of(), groups);
            }
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Không thể truy vấn dữ liệu lịch: " + e.getMessage());
        }
    }

    private BaseDraft buildBaseDraft(Mode mode, DbContext ctx, DraftInput input, ZoneId zoneId) {
        if (mode == Mode.EDIT) {
            Event ev = ctx.existingEvent();
            String title = (input != null && notBlank(input.title())) ? input.title().trim() : ev.getTitle();
            String desc = (input != null && input.description() != null) ? trimToNull(input.description()) : ev.getDescription();
            String loc = (input != null && input.location() != null) ? trimToNull(input.location()) : ev.getLocation();
            String meetingUrl = (input != null && input.meetingUrl() != null)
                    ? com.mycompany.teamalarm.util.MeetingUrlValidator.tryNormalizeOrNull(input.meetingUrl())
                    : ev.getMeetingUrl();
            String color = (input != null && notBlank(input.color())) ? input.color().trim().toUpperCase(Locale.ROOT) : ev.getColor();
            OffsetDateTime start = parseOffsetFlexible(input != null ? input.startTime() : null, zoneId);
            if (start == null) {
                start = ev.getStartTime().atZoneSameInstant(zoneId).toOffsetDateTime();
            }
            OffsetDateTime end = parseOffsetFlexible(input != null ? input.endTime() : null, zoneId);
            if (end == null) {
                end = ev.getEndTime().atZoneSameInstant(zoneId).toOffsetDateTime();
            }
            List<EventReminderDao.ReminderSlot> reminders = (input != null && input.reminders() != null)
                    ? normalizeExistingReminders(input.reminders())
                    : ctx.existingReminders();
            return new BaseDraft(
                    ev.getGroupId(), ev.getGroupName(), title, desc, loc, color, start, end, reminders, meetingUrl);
        }

        if (input == null) {
            return null;
        }
        String groupName = null;
        if (input.groupId() != null) {
            for (Group g : ctx.userGroups()) {
                if (g.getId().equals(input.groupId())) {
                    groupName = g.getName();
                    break;
                }
            }
        }
        return new BaseDraft(
                input.groupId(),
                groupName,
                trimToNull(input.title()),
                trimToNull(input.description()),
                trimToNull(input.location()),
                notBlank(input.color()) ? input.color().trim().toUpperCase(Locale.ROOT) : null,
                parseOffsetFlexible(input.startTime(), zoneId),
                parseOffsetFlexible(input.endTime(), zoneId),
                input.reminders() != null ? normalizeExistingReminders(input.reminders()) : null,
                com.mycompany.teamalarm.util.MeetingUrlValidator.tryNormalizeOrNull(input.meetingUrl())
        );
    }

    private AiEventDraft mergeAndValidateDraft(
            Mode mode,
            boolean hasBaseDraft,
            BaseDraft base,
            DbContext ctx,
            JsonObject ai,
            ZonedDateTime nowZoned,
            ZoneId zoneId,
            Set<String> warnings) {

        // 1. Phạm vi nhóm (groupId / groupName)
        Long aiGroupId = getNullableLong(ai, "groupId");
        String unmatchedMention = trimToNull(getNullableString(ai, "unmatchedGroupMention"));
        Long resolvedGroupId = null;
        String resolvedGroupName = null;

        if (mode == Mode.EDIT) {
            resolvedGroupId = ctx.existingEvent().getGroupId();
            resolvedGroupName = ctx.existingEvent().getGroupName();
            boolean triedSwitch = false;
            if (aiGroupId != null) {
                if (aiGroupId == -1L && resolvedGroupId != null) {
                    triedSwitch = true;
                } else if (aiGroupId > 0L && !aiGroupId.equals(resolvedGroupId)) {
                    triedSwitch = true;
                }
            }
            if (triedSwitch || unmatchedMention != null) {
                warnings.add("Chế độ sửa nhanh giữ nguyên phạm vi lịch hiện tại và không tự chuyển nhóm.");
            }
        } else {
            Map<Long, Group> groupById = new LinkedHashMap<>();
            for (Group g : ctx.userGroups()) {
                groupById.put(g.getId(), g);
            }
            if (aiGroupId != null) {
                if (aiGroupId == -1L) {
                    resolvedGroupId = null;
                    resolvedGroupName = null;
                } else {
                    Group g = groupById.get(aiGroupId);
                    if (g == null) {
                        warnings.add("Không tìm thấy nhóm phù hợp nên đã chọn Lịch cá nhân.");
                    } else if (!canCreateInGroup(g)) {
                        warnings.add(String.format(
                                "Bạn chỉ có quyền Xem (%s) trong nhóm \"%s\" nên đã chuyển về Lịch cá nhân.",
                                g.getCurrentUserRole(), g.getName()));
                    } else {
                        resolvedGroupId = g.getId();
                        resolvedGroupName = g.getName();
                    }
                }
            } else if (unmatchedMention != null) {
                warnings.add(String.format(
                        "Không tìm thấy nhóm khớp với \"%s\" nên đã chọn Lịch cá nhân.",
                        unmatchedMention));
            } else if (hasBaseDraft && base != null && base.groupId() != null) {
                Group baseGroup = groupById.get(base.groupId());
                if (baseGroup != null && canCreateInGroup(baseGroup)) {
                    resolvedGroupId = baseGroup.getId();
                    resolvedGroupName = baseGroup.getName();
                }
            }
        }

        // 2. Thời gian (startTime / endTime)
        String aiStartRaw = trimToNull(getNullableString(ai, "startTime"));
        OffsetDateTime parsedStart = parseOffsetFlexible(aiStartRaw, zoneId);
        boolean startChanged = false;
        OffsetDateTime startTime;

        if (parsedStart != null) {
            startTime = parsedStart;
            startChanged = hasBaseDraft && base != null && base.startTime() != null
                    && !parsedStart.isEqual(base.startTime());
        } else if (hasBaseDraft && base != null && base.startTime() != null) {
            startTime = base.startTime();
            if (aiStartRaw != null) {
                warnings.add("Không đọc được giờ bắt đầu mới nên giữ nguyên thời gian hiện tại.");
            }
        } else {
            startTime = nowZoned.truncatedTo(ChronoUnit.HOURS).plusHours(1).toOffsetDateTime();
            warnings.add("Không xác định được giờ bắt đầu nên tạm chọn mốc tròn giờ kế tiếp.");
        }

        String aiEndRaw = trimToNull(getNullableString(ai, "endTime"));
        OffsetDateTime parsedEnd = parseOffsetFlexible(aiEndRaw, zoneId);
        OffsetDateTime endTime;

        if (parsedEnd != null) {
            endTime = parsedEnd;
        } else if (hasBaseDraft && base != null && base.endTime() != null) {
            if (startChanged && base.startTime() != null) {
                Duration origDur = Duration.between(base.startTime(), base.endTime());
                if (origDur.isNegative()) {
                    origDur = Duration.ofHours(1);
                }
                endTime = startTime.plus(origDur);
            } else {
                endTime = base.endTime();
            }
            if (aiEndRaw != null) {
                warnings.add("Không đọc được giờ kết thúc mới nên giữ thời lượng hiện tại.");
            }
        } else {
            endTime = startTime.plusHours(1);
            warnings.add("Không nêu giờ kết thúc nên mặc định thời lượng 1 giờ.");
        }

        if (endTime.isBefore(startTime)) {
            endTime = startTime.plusHours(1);
            warnings.add("Giờ kết thúc nhỏ hơn giờ bắt đầu nên đã điều chỉnh thành thời lượng 1 giờ.");
        }

        // 3. Tiêu đề, địa điểm, mô tả, màu sắc
        String aiTitle = trimToNull(getNullableString(ai, "title"));
        String title;
        if (aiTitle != null) {
            title = truncate(aiTitle, MAX_TITLE_LENGTH);
        } else if (hasBaseDraft && base != null && notBlank(base.title())) {
            title = truncate(base.title(), MAX_TITLE_LENGTH);
        } else {
            title = "Sự kiện mới";
            warnings.add("Chưa xác định được tiêu đề nên tạm đặt là \"Sự kiện mới\".");
        }

        boolean clearLocation = getBooleanOrFalse(ai, "clearLocation");
        String aiLocation = trimToNull(getNullableString(ai, "location"));
        String location;
        if (clearLocation) {
            location = null;
        } else if (aiLocation != null) {
            location = truncate(aiLocation, MAX_LOCATION_LENGTH);
        } else if (hasBaseDraft && base != null) {
            location = base.location();
        } else {
            location = null;
        }

        String rawAiMeetingUrl = trimToNull(getNullableString(ai, "meetingUrl"));
        String meetingUrl;
        if (rawAiMeetingUrl != null) {
            meetingUrl = com.mycompany.teamalarm.util.MeetingUrlValidator.tryNormalizeOrNull(rawAiMeetingUrl);
            if (meetingUrl == null) {
                warnings.add("Bỏ qua link họp do AI đề xuất vì URL không hợp lệ.");
            }
        } else if (hasBaseDraft && base != null) {
            meetingUrl = base.meetingUrl();
        } else {
            meetingUrl = null;
        }

        boolean clearDescription = getBooleanOrFalse(ai, "clearDescription");
        String aiDescription = trimToNull(getNullableString(ai, "description"));
        String description;
        if (clearDescription) {
            description = null;
        } else if (aiDescription != null) {
            description = aiDescription;
        } else if (hasBaseDraft && base != null) {
            description = base.description();
        } else {
            description = null;
        }

        String aiColor = trimToNull(getNullableString(ai, "color"));
        String normalizedAiColor = (aiColor != null) ? aiColor.toUpperCase(Locale.ROOT) : null;
        String color;
        if (normalizedAiColor != null && ALLOWED_COLORS.contains(normalizedAiColor)) {
            color = normalizedAiColor;
        } else if (hasBaseDraft && base != null && notBlank(base.color())
                && ALLOWED_COLORS.contains(base.color().toUpperCase(Locale.ROOT))) {
            color = base.color().toUpperCase(Locale.ROOT);
        } else {
            color = DEFAULT_COLOR;
        }

        // 4. Nhắc nhở
        List<EventReminderDao.ReminderSlot> reminders;
        if (ai.has("reminders") && !ai.get("reminders").isJsonNull() && ai.get("reminders").isJsonArray()) {
            reminders = sanitizeAiReminders(ai.getAsJsonArray("reminders"), warnings);
        } else if (hasBaseDraft && base != null && base.reminders() != null) {
            reminders = base.reminders();
        } else {
            reminders = DEFAULT_REMINDERS;
        }

        // 5. Gộp tối đa 3 ghi chú suy luận từ AI
        if (ai.has("assumptions") && ai.get("assumptions").isJsonArray()) {
            int added = 0;
            for (JsonElement el : ai.getAsJsonArray("assumptions")) {
                if (added >= 3) {
                    break;
                }
                if (el != null && !el.isJsonNull() && el.isJsonPrimitive()) {
                    String note = trimToNull(el.getAsString());
                    if (note != null && warnings.add(note)) {
                        added++;
                    }
                }
            }
        }

        return new AiEventDraft(
                resolvedGroupId,
                resolvedGroupName,
                title,
                description,
                location,
                color,
                startTime,
                endTime,
                reminders,
                meetingUrl
        );
    }

    private List<EventReminderDao.ReminderSlot> sanitizeAiReminders(JsonArray arr, Set<String> warnings) {
        Set<EventReminderDao.ReminderSlot> unique = new LinkedHashSet<>();
        boolean downgradedEmail = false;

        for (JsonElement el : arr) {
            if (unique.size() >= MAX_REMINDERS) {
                break;
            }
            if (el == null || !el.isJsonObject()) {
                continue;
            }
            JsonObject obj = el.getAsJsonObject();
            Long rawMin = getNullableLong(obj, "remindBeforeMinutes");
            if (rawMin == null || rawMin < 0) {
                continue;
            }
            int minutes = (int) Math.min(rawMin, MAX_REMIND_BEFORE_MINUTES);

            String rawChannel = trimToNull(getNullableString(obj, "channel"));
            ReminderChannel channel = parseReminderChannel(rawChannel);
            if (!mailEnabled && (channel == ReminderChannel.EMAIL || channel == ReminderChannel.BOTH)) {
                channel = ReminderChannel.WEBSOCKET;
                downgradedEmail = true;
            }
            unique.add(new EventReminderDao.ReminderSlot(minutes, channel));
        }

        if (downgradedEmail) {
            warnings.add("Máy chủ chưa bật gửi email nên đã chuyển nhắc nhở sang thông báo web.");
        }
        return List.copyOf(unique);
    }

    private List<AiConflictItem> findConflicts(
            Long actorId,
            Mode mode,
            Long editEventId,
            OffsetDateTime startTime,
            OffsetDateTime endTime) {
        OffsetDateTime queryEnd = endTime.isAfter(startTime) ? endTime : startTime.plusMinutes(1);
        List<Event> candidates;
        try {
            candidates = eventDao.findUnifiedCalendarForUser(
                    actorId, startTime.minusSeconds(1), queryEnd, false);
        } catch (SQLException e) {
            LOG.warn("Không thể kiểm tra trùng lịch cho user={}: {}", actorId, e.getMessage());
            return List.of();
        }

        List<AiConflictItem> conflicts = new ArrayList<>();
        for (Event ev : candidates) {
            if (conflicts.size() >= MAX_CONFLICTS) {
                break;
            }
            if (mode == Mode.EDIT && ev.getId().equals(editEventId)) {
                continue;
            }
            if (ev.getCurrentUserRsvp() == RsvpStatus.DECLINED) {
                continue;
            }
            if (ev.getStartTime() == null || ev.getEndTime() == null) {
                continue;
            }

            boolean overlaps;
            if (ev.getEndTime().isAfter(ev.getStartTime())) {
                // Lịch có thời lượng: bỏ qua các lịch liền kề không chồng lấn (VD: 18:00-19:00 và 19:00-20:00)
                overlaps = ev.getStartTime().isBefore(queryEnd) && ev.getEndTime().isAfter(startTime);
            } else {
                // Lịch 0 phút (end == start): bắt cả trường hợp trùng đúng biên startTime
                overlaps = !ev.getStartTime().isBefore(startTime) && ev.getStartTime().isBefore(queryEnd);
            }
            if (!overlaps) {
                continue;
            }
            conflicts.add(new AiConflictItem(
                    ev.getId(),
                    ev.getTitle(),
                    ev.getStartTime(),
                    ev.getEndTime(),
                    ev.getGroupId(),
                    ev.getGroupName()
            ));
        }
        return conflicts;
    }

    private String buildSystemInstruction(Mode mode, boolean hasBaseDraft) {
        StringBuilder sb = new StringBuilder();
        sb.append("""
                Bạn là trợ lý phân tích lịch hẹn tiếng Việt cho ứng dụng TeamAlarm.
                Nhiệm vụ: đọc câu lệnh tiếng Việt của người dùng và trả về đúng JSON theo responseSchema.
                Quy tắc chung:
                1. Tất cả thời gian startTime / endTime phải ở định dạng ISO-8601 kèm offset của múi giờ được cung cấp (ví dụ 2026-12-31T19:00:00+07:00).
                2. Hiểu các mốc tương đối tiếng Việt dựa trên currentDateTime và weekday (ví dụ: "ngày mai", "thứ 5 tuần này", "tối thứ 6", "19h30", "8 rưỡi sáng", "kéo dài 2 tiếng").
                3. Màu color chỉ được chọn trong danh sách: #2563EB, #10B981, #7C3AED, #EF4444, #F59E0B, #06B6D4, #EC4899, #64748B. Nếu không rõ thì để null.
                4. Nhắc nhở reminders: chỉ điền mảng khi người dùng có đề cập nhắc nhở; nếu người dùng chủ động nói "không nhắc" / "tắt nhắc" thì trả mảng rỗng []; nếu không đề cập thì trả null.
                5. Kênh nhắc nhở channel: WEBSOCKET (thông báo web/mặc định), EMAIL (email), BOTH (cả hai).
                6. Mảng assumptions: tối đa 2 ghi chú ngắn tiếng Việt khi bạn tự suy luận (ví dụ: buổi tối nên hiểu 7h là 19:00). Không lặp lại cảnh báo mặc định 1 giờ nếu không cần.
                """);
        if (hasBaseDraft) {
            sb.append("""
                    7. ĐANG CÓ BẢN NHÁP NỀN (currentDraft): mọi trường người dùng KHÔNG yêu cầu thay đổi phải trả về null (không xóa, không bịa lại).
                       - Chỉ trả clearLocation=true khi người dùng chủ động yêu cầu xóa/bỏ địa điểm.
                       - Chỉ trả clearDescription=true khi người dùng chủ động yêu cầu xóa/bỏ mô tả.
                       - Nếu người dùng chỉ dời giờ bắt đầu (startTime) mà không nói giờ kết thúc mới thì để endTime=null.
                    """);
        }
        if (mode == Mode.EDIT) {
            sb.append("8. Chế độ EDIT: không được đổi nhóm của sự kiện; để groupId=null trừ khi người dùng cố tình đòi chuyển nhóm.\n");
        } else {
            sb.append("""
                    8. Chế độ CREATE: đối chiếu tên nhóm người dùng nhắc tới với danh sách userGroups.
                       - Nếu khớp rõ ràng một nhóm -> trả groupId là id của nhóm đó.
                       - Nếu người dùng nhắc tới một nhóm không khớp bất kỳ tên nào trong userGroups -> để groupId=null và điền unmatchedGroupMention.
                       - Nếu đang có currentDraft thuộc nhóm và người dùng chủ động nói chuyển về "lịch cá nhân" -> trả groupId=-1.
                       - Nếu không nhắc tới nhóm -> để groupId=null và unmatchedGroupMention=null.
                    """);
        }
        return sb.toString();
    }

    private String buildUserContent(
            Mode mode,
            String prompt,
            ZonedDateTime nowZoned,
            ZoneId zoneId,
            List<Group> userGroups,
            BaseDraft baseDraft,
            boolean hasBaseDraft) {
        JsonObject ctx = new JsonObject();
        ctx.addProperty("mode", mode.name());
        ctx.addProperty("timezone", zoneId.getId());
        ctx.addProperty("currentDateTime", nowZoned.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME));
        ctx.addProperty("currentWeekday", vietnameseWeekday(nowZoned.getDayOfWeek()));

        if (mode == Mode.CREATE) {
            JsonArray groupsArr = new JsonArray();
            for (Group g : userGroups) {
                JsonObject gObj = new JsonObject();
                gObj.addProperty("id", g.getId());
                gObj.addProperty("name", g.getName());
                gObj.addProperty("role", g.getCurrentUserRole().name());
                gObj.addProperty("canCreate", canCreateInGroup(g));
                groupsArr.add(gObj);
            }
            ctx.add("userGroups", groupsArr);
        }

        if (hasBaseDraft && baseDraft != null) {
            JsonObject baseObj = new JsonObject();
            if (baseDraft.groupId() != null) {
                baseObj.addProperty("groupId", baseDraft.groupId());
            }
            if (baseDraft.groupName() != null) {
                baseObj.addProperty("groupName", baseDraft.groupName());
            }
            if (baseDraft.title() != null) {
                baseObj.addProperty("title", baseDraft.title());
            }
            if (baseDraft.description() != null) {
                baseObj.addProperty("description", baseDraft.description());
            }
            if (baseDraft.location() != null) {
                baseObj.addProperty("location", baseDraft.location());
            }
            if (baseDraft.meetingUrl() != null) {
                baseObj.addProperty("meetingUrl", baseDraft.meetingUrl());
            }
            if (baseDraft.color() != null) {
                baseObj.addProperty("color", baseDraft.color());
            }
            if (baseDraft.startTime() != null) {
                baseObj.addProperty("startTime", baseDraft.startTime().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME));
            }
            if (baseDraft.endTime() != null) {
                baseObj.addProperty("endTime", baseDraft.endTime().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME));
            }
            if (baseDraft.reminders() != null) {
                JsonArray remArr = new JsonArray();
                for (EventReminderDao.ReminderSlot slot : baseDraft.reminders()) {
                    JsonObject rObj = new JsonObject();
                    rObj.addProperty("remindBeforeMinutes", slot.remindBeforeMinutes());
                    rObj.addProperty("channel", slot.channel().name());
                    remArr.add(rObj);
                }
                baseObj.add("reminders", remArr);
            }
            ctx.add("currentDraft", baseObj);
        }

        ctx.addProperty("userPrompt", prompt);
        return ctx.toString();
    }

    private JsonObject buildResponseSchema() {
        JsonObject props = new JsonObject();
        props.add("title", schemaType("STRING", true));
        props.add("description", schemaType("STRING", true));
        props.add("clearDescription", schemaType("BOOLEAN", true));
        props.add("location", schemaType("STRING", true));
        props.add("clearLocation", schemaType("BOOLEAN", true));
        props.add("meetingUrl", schemaType("STRING", true));
        props.add("color", schemaType("STRING", true));
        props.add("groupId", schemaType("INTEGER", true));
        props.add("unmatchedGroupMention", schemaType("STRING", true));
        props.add("startTime", schemaType("STRING", true));
        props.add("endTime", schemaType("STRING", true));

        JsonObject remProps = new JsonObject();
        remProps.add("remindBeforeMinutes", schemaType("INTEGER", false));
        JsonObject channelSchema = schemaType("STRING", false);
        JsonArray channelEnum = new JsonArray();
        channelEnum.add("WEBSOCKET");
        channelEnum.add("EMAIL");
        channelEnum.add("BOTH");
        channelSchema.add("enum", channelEnum);
        remProps.add("channel", channelSchema);

        JsonObject remItem = new JsonObject();
        remItem.addProperty("type", "OBJECT");
        remItem.add("properties", remProps);
        JsonArray remReq = new JsonArray();
        remReq.add("remindBeforeMinutes");
        remReq.add("channel");
        remItem.add("required", remReq);

        JsonObject remindersSchema = schemaType("ARRAY", true);
        remindersSchema.add("items", remItem);
        props.add("reminders", remindersSchema);

        JsonObject assumptionsSchema = schemaType("ARRAY", true);
        assumptionsSchema.add("items", schemaType("STRING", false));
        props.add("assumptions", assumptionsSchema);

        JsonObject root = new JsonObject();
        root.addProperty("type", "OBJECT");
        root.add("properties", props);
        return root;
    }

    private static JsonObject schemaType(String type, boolean nullable) {
        JsonObject o = new JsonObject();
        o.addProperty("type", type);
        if (nullable) {
            o.addProperty("nullable", true);
        }
        return o;
    }

    private static ZoneId resolveZoneId(String raw) {
        if (raw == null || raw.isBlank()) {
            return ZoneId.of(DEFAULT_TIMEZONE);
        }
        try {
            return ZoneId.of(raw.trim());
        } catch (DateTimeException e) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Múi giờ không hợp lệ: " + raw);
        }
    }

    private static OffsetDateTime parseOffsetFlexible(String raw, ZoneId zoneId) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        try {
            return OffsetDateTime.parse(trimmed).atZoneSameInstant(zoneId).toOffsetDateTime();
        } catch (DateTimeParseException ignored) {
            // thử dạng LocalDateTime không kèm offset
        }
        try {
            return LocalDateTime.parse(trimmed).atZone(zoneId).toOffsetDateTime();
        } catch (DateTimeParseException ignored) {
            return null;
        }
    }

    private static List<EventReminderDao.ReminderSlot> normalizeExistingReminders(
            List<EventReminderDao.ReminderSlot> raw) {
        Set<EventReminderDao.ReminderSlot> clean = new LinkedHashSet<>();
        for (EventReminderDao.ReminderSlot slot : raw) {
            if (slot == null || slot.remindBeforeMinutes() < 0) {
                continue;
            }
            int min = Math.min(slot.remindBeforeMinutes(), MAX_REMIND_BEFORE_MINUTES);
            ReminderChannel ch = slot.channel() != null ? slot.channel() : ReminderChannel.WEBSOCKET;
            clean.add(new EventReminderDao.ReminderSlot(min, ch));
            if (clean.size() >= MAX_REMINDERS) {
                break;
            }
        }
        return List.copyOf(clean);
    }

    private static ReminderChannel parseReminderChannel(String raw) {
        if (raw == null) {
            return ReminderChannel.WEBSOCKET;
        }
        return switch (raw.toUpperCase(Locale.ROOT)) {
            case "EMAIL" -> ReminderChannel.EMAIL;
            case "BOTH" -> ReminderChannel.BOTH;
            default -> ReminderChannel.WEBSOCKET;
        };
    }

    private static boolean canCreateInGroup(Group group) {
        return group != null
                && PermissionGuard.roleRank(group.getCurrentUserRole()) >= PermissionGuard.roleRank(GroupRoleCode.EDITOR);
    }

    private static String vietnameseWeekday(DayOfWeek dow) {
        return switch (dow) {
            case MONDAY -> "Thứ hai";
            case TUESDAY -> "Thứ ba";
            case WEDNESDAY -> "Thứ tư";
            case THURSDAY -> "Thứ năm";
            case FRIDAY -> "Thứ sáu";
            case SATURDAY -> "Thứ bảy";
            case SUNDAY -> "Chủ nhật";
        };
    }

    private static String getNullableString(JsonObject obj, String key) {
        if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) {
            return null;
        }
        try {
            return obj.get(key).getAsString();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static Long getNullableLong(JsonObject obj, String key) {
        if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) {
            return null;
        }
        try {
            return obj.get(key).getAsLong();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static boolean getBooleanOrFalse(JsonObject obj, String key) {
        if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) {
            return false;
        }
        try {
            return obj.get(key).getAsBoolean();
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static String trimToNull(String s) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }

    private static String truncate(String s, int max) {
        return (s.length() <= max) ? s : s.substring(0, max);
    }
}
