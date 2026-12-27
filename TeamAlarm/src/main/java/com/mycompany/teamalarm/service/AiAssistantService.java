package com.mycompany.teamalarm.service;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mycompany.teamalarm.ai.GeminiClient;
import com.mycompany.teamalarm.ai.GeminiClientException;
import com.mycompany.teamalarm.dao.EventDao;
import com.mycompany.teamalarm.dao.GroupDao;
import com.mycompany.teamalarm.dao.TaskDao;
import com.mycompany.teamalarm.db.DatabaseManager;
import com.mycompany.teamalarm.model.Event;
import com.mycompany.teamalarm.model.EventStatus;
import com.mycompany.teamalarm.model.GroupMember;
import com.mycompany.teamalarm.model.RsvpStatus;
import com.mycompany.teamalarm.model.Task;
import com.mycompany.teamalarm.model.TaskPriority;
import com.mycompany.teamalarm.model.TaskStatus;
import com.mycompany.teamalarm.recurrence.RecurrenceRule;
import com.mycompany.teamalarm.security.AiRateLimiter;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Nghiệp vụ trợ lý AI nâng cao:
 * 1. Briefing tóm tắt lịch Hôm nay / 7 ngày tới (có fallback phân tích nhanh cục bộ khi thiếu Gemini key / lỗi).
 * 2. Gợi ý checklist việc con cho Task.
 * 3. Trích xuất Action Items từ ghi chú cuộc họp (chỉ trả bản nháp, tự khớp thành viên nhóm thật).
 */
public class AiAssistantService {

    private static final Logger LOG = LoggerFactory.getLogger(AiAssistantService.class);
    private static final DateTimeFormatter SHORT_DT = DateTimeFormatter.ofPattern("dd/MM HH:mm");

    private final DatabaseManager db;
    private final EventService eventService;
    private final EventDao eventDao;
    private final TaskDao taskDao;
    private final GroupDao groupDao;
    private final PermissionGuard permissionGuard;
    private final AiRateLimiter rateLimiter;
    private final GeminiClient geminiClient;
    private final boolean aiEnabled;
    private final Clock clock;

    public AiAssistantService(
            DatabaseManager db,
            EventService eventService,
            EventDao eventDao,
            TaskDao taskDao,
            GroupDao groupDao,
            PermissionGuard permissionGuard,
            AiRateLimiter rateLimiter,
            GeminiClient geminiClient,
            boolean aiEnabled) {
        this(db, eventService, eventDao, taskDao, groupDao, permissionGuard,
                rateLimiter, geminiClient, aiEnabled, Clock.systemUTC());
    }

    public AiAssistantService(
            DatabaseManager db,
            EventService eventService,
            EventDao eventDao,
            TaskDao taskDao,
            GroupDao groupDao,
            PermissionGuard permissionGuard,
            AiRateLimiter rateLimiter,
            GeminiClient geminiClient,
            boolean aiEnabled,
            Clock clock) {
        this.db = db;
        this.eventService = eventService;
        this.eventDao = eventDao;
        this.taskDao = taskDao;
        this.groupDao = groupDao;
        this.permissionGuard = permissionGuard;
        this.rateLimiter = rateLimiter;
        this.geminiClient = geminiClient;
        this.aiEnabled = aiEnabled;
        this.clock = clock;
    }

    public record BriefingEventRef(Long id, String title, String startTime, String endTime, String groupName, boolean conflict) {
    }

    public record BriefingTaskRef(Long id, String title, String priority, String dueAt, boolean overdue, String groupName) {
    }

    public record BriefingStats(
            int eventCount,
            int totalMeetingMinutes,
            int conflictCount,
            int overdueTaskCount,
            int dueTaskCount,
            List<BriefingEventRef> upcomingEvents,
            List<BriefingTaskRef> upcomingTasks) {
    }

    public record BriefingResponse(
            String range,
            String source, // GEMINI | LOCAL_SMART
            String headline,
            String summary,
            List<String> topPriorities,
            List<String> warnings,
            BriefingStats stats) {
    }

    public record ActionItemDraft(
            String title,
            String description,
            String priority,
            String dueAt,
            Long suggestedAssigneeId,
            String suggestedAssigneeName) {
    }

    public record ActionItemsResponse(
            Long eventId,
            Long groupId,
            boolean canCreateGroupTasks,
            List<ActionItemDraft> items,
            List<String> warnings) {
    }

    public BriefingResponse generateBriefing(Long actorId, String rangeRaw, String timezoneRaw) {
        String range = (rangeRaw != null && "WEEK".equalsIgnoreCase(rangeRaw.trim())) ? "WEEK" : "TODAY";
        ZoneId zone = RecurrenceRule.resolveZone(timezoneRaw);
        ZonedDateTime nowZ = ZonedDateTime.ofInstant(clock.instant(), zone);
        OffsetDateTime from = LocalDate.from(nowZ).atStartOfDay(zone).toOffsetDateTime();
        OffsetDateTime to = range.equals("WEEK")
                ? LocalDate.from(nowZ).plusDays(7).atTime(LocalTime.MAX).atZone(zone).toOffsetDateTime()
                : LocalDate.from(nowZ).atTime(LocalTime.MAX).atZone(zone).toOffsetDateTime();

        List<Event> events;
        List<Task> openTasks;
        try (Connection conn = db.getConnection()) {
            events = eventService.getExpandedCalendarForUser(conn, actorId, from, to, false).stream()
                    .filter(e -> e.getStatus() != EventStatus.CANCELLED && e.getCurrentUserRsvp() != RsvpStatus.DECLINED)
                    .sorted(Comparator.comparing(Event::getStartTime))
                    .toList();

            TaskDao.TaskFilter filter = new TaskDao.TaskFilter(
                    "ALL", null, null,
                    List.of(TaskStatus.TODO, TaskStatus.IN_PROGRESS),
                    null, false, false, null, null, null);
            openTasks = taskDao.findTasksForUser(conn, actorId, filter);
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi tổng hợp lịch trình", e);
        }

        // Phân tích trùng lịch & tổng phút họp
        Set<Long> conflictKeys = new HashSet<>();
        int conflictCount = 0;
        int totalMinutes = 0;
        for (int i = 0; i < events.size(); i++) {
            Event a = events.get(i);
            totalMinutes += (int) Math.max(0, Duration.between(a.getStartTime(), a.getEndTime()).toMinutes());
            for (int j = i + 1; j < events.size(); j++) {
                Event b = events.get(j);
                if (b.getStartTime().isBefore(a.getEndTime())) {
                    conflictCount++;
                    conflictKeys.add((long) i);
                    conflictKeys.add((long) j);
                } else {
                    break;
                }
            }
        }

        OffsetDateTime nowOdt = nowZ.toOffsetDateTime();
        List<Task> overdueTasks = openTasks.stream()
                .filter(t -> t.getDueAt() != null && t.getDueAt().isBefore(nowOdt))
                .sorted(Comparator.comparing(Task::getDueAt))
                .toList();
        List<Task> dueInRange = openTasks.stream()
                .filter(t -> t.getDueAt() != null && !t.getDueAt().isBefore(nowOdt) && !t.getDueAt().isAfter(to))
                .sorted(Comparator.comparing(Task::getDueAt))
                .toList();

        List<BriefingEventRef> evRefs = new ArrayList<>();
        for (int i = 0; i < Math.min(events.size(), 8); i++) {
            Event e = events.get(i);
            evRefs.add(new BriefingEventRef(
                    e.getId(), e.getTitle(), e.getStartTime().toString(), e.getEndTime().toString(),
                    e.getGroupName(), conflictKeys.contains((long) i)));
        }
        List<BriefingTaskRef> taskRefs = new ArrayList<>();
        for (Task t : overdueTasks) {
            if (taskRefs.size() >= 8) break;
            taskRefs.add(new BriefingTaskRef(
                    t.getId(), t.getTitle(), t.getPriority().name(),
                    t.getDueAt() != null ? t.getDueAt().toString() : null, true, t.getGroupName()));
        }
        for (Task t : dueInRange) {
            if (taskRefs.size() >= 8) break;
            taskRefs.add(new BriefingTaskRef(
                    t.getId(), t.getTitle(), t.getPriority().name(),
                    t.getDueAt() != null ? t.getDueAt().toString() : null, false, t.getGroupName()));
        }

        BriefingStats stats = new BriefingStats(
                events.size(), totalMinutes, conflictCount, overdueTasks.size(), dueInRange.size(), evRefs, taskRefs);

        BriefingResponse local = buildLocalBriefing(range, zone, events, overdueTasks, dueInRange, stats);
        if (!aiEnabled || geminiClient == null) {
            return local;
        }

        try {
            if (rateLimiter != null) {
                rateLimiter.checkUser(actorId);
            }
            return callGeminiBriefing(range, zone, nowZ, events, overdueTasks, dueInRange, stats, local);
        } catch (ServiceException | GeminiClientException ex) {
            LOG.warn("Gemini briefing không khả dụng, tự chuyển sang LOCAL_SMART: {}", ex.getMessage());
            List<String> w = new ArrayList<>(local.warnings());
            w.add("Trợ lý AI tạm bận — đang hiển thị bản phân tích nhanh cục bộ.");
            return new BriefingResponse(local.range(), "LOCAL_SMART", local.headline(),
                    local.summary(), local.topPriorities(), w, local.stats());
        }
    }

    public List<String> suggestTaskChecklist(
            Long actorId,
            String title,
            String description,
            List<String> existingItems) {
        if (!aiEnabled || geminiClient == null) {
            throw new ServiceException(ErrorCode.AI_UNAVAILABLE, "Tính năng AI chưa được bật trên máy chủ.");
        }
        String cleanTitle = (title == null) ? "" : title.trim();
        if (cleanTitle.isEmpty()) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Vui lòng nhập tiêu đề công việc trước khi nhờ AI gợi ý.");
        }
        if (cleanTitle.length() > 200) {
            cleanTitle = cleanTitle.substring(0, 200);
        }
        String cleanDesc = (description == null) ? "" : description.trim();
        if (cleanDesc.length() > 1000) {
            cleanDesc = cleanDesc.substring(0, 1000);
        }
        if (rateLimiter != null) {
            rateLimiter.checkUser(actorId);
        }

        Set<String> existingLower = new HashSet<>();
        List<String> existingClean = new ArrayList<>();
        if (existingItems != null) {
            for (String s : existingItems) {
                if (s != null && !s.isBlank()) {
                    existingLower.add(s.trim().toLowerCase(Locale.ROOT));
                    existingClean.add(s.trim());
                }
            }
        }

        String sysPrompt = """
                Bạn là trợ lý quản lý công việc cho nhóm người Việt.
                Hãy đề xuất 4 đến 7 bước việc con (checklist) ngắn gọn, cụ thể, dễ làm ngay bằng tiếng Việt.
                Mỗi bước không quá 120 ký tự. Không lặp lại các bước đã tồn tại.
                Chỉ trả về JSON theo đúng schema.
                """;
        String userPrompt = "Tiêu đề công việc: " + cleanTitle
                + (cleanDesc.isEmpty() ? "" : "\nMô tả: " + cleanDesc)
                + (existingClean.isEmpty() ? "" : "\nCác bước đã có (không lặp lại): " + String.join("; ", existingClean));

        JsonObject schema = new JsonObject();
        schema.addProperty("type", "OBJECT");
        JsonObject props = new JsonObject();
        JsonObject itemsProp = new JsonObject();
        itemsProp.addProperty("type", "ARRAY");
        JsonObject itemStr = new JsonObject();
        itemStr.addProperty("type", "STRING");
        itemsProp.add("items", itemStr);
        props.add("items", itemsProp);
        schema.add("properties", props);
        JsonArray req = new JsonArray();
        req.add("items");
        schema.add("required", req);

        try {
            JsonObject resp = geminiClient.generateStructuredJson(sysPrompt, userPrompt, schema);
            List<String> out = new ArrayList<>();
            if (resp.has("items") && resp.get("items").isJsonArray()) {
                for (JsonElement el : resp.getAsJsonArray("items")) {
                    if (el == null || el.isJsonNull()) continue;
                    String s = el.getAsString().trim();
                    if (s.isEmpty()) continue;
                    if (s.length() > 120) s = s.substring(0, 120);
                    String lower = s.toLowerCase(Locale.ROOT);
                    if (!existingLower.contains(lower)) {
                        existingLower.add(lower);
                        out.add(s);
                    }
                    if (out.size() >= 8) break;
                }
            }
            return out;
        } catch (GeminiClientException e) {
            throw new ServiceException(
                    e.getKind() == GeminiClientException.Kind.RATE_LIMITED ? ErrorCode.RATE_LIMITED : ErrorCode.AI_UNAVAILABLE,
                    e.getMessage(), e);
        }
    }

    public ActionItemsResponse extractActionItems(
            Long actorId,
            Long eventId,
            String notes,
            String timezoneRaw) {
        if (!aiEnabled || geminiClient == null) {
            throw new ServiceException(ErrorCode.AI_UNAVAILABLE, "Tính năng AI chưa được bật trên máy chủ.");
        }
        String cleanNotes = (notes == null) ? "" : notes.trim();
        if (cleanNotes.isEmpty()) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Vui lòng dán ghi chú hoặc biên bản cuộc họp.");
        }
        if (cleanNotes.length() > 4000) {
            cleanNotes = cleanNotes.substring(0, 4000);
        }
        if (eventId == null) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Thiếu mã sự kiện (eventId).");
        }
        ZoneId zone = RecurrenceRule.resolveZone(timezoneRaw);

        Event ev;
        List<GroupMember> members = List.of();
        boolean canCreateGroupTasks = true;
        try (Connection conn = db.getConnection()) {
            ev = eventDao.findById(conn, eventId, actorId)
                    .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy sự kiện"));
            if (ev.getGroupId() != null) {
                GroupMember actorMember = permissionGuard.requireGroupMember(conn, ev.getGroupId(), actorId);
                canCreateGroupTasks = actorMember.isCanCreateEvent();
                members = groupDao.findMembers(conn, ev.getGroupId());
            } else if (!ev.getCreatedBy().equals(actorId)) {
                throw new ServiceException(ErrorCode.FORBIDDEN, "Bạn không có quyền xem sự kiện cá nhân này");
            }
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi đọc sự kiện", e);
        }

        if (rateLimiter != null) {
            rateLimiter.checkUser(actorId);
        }

        Map<Long, GroupMember> memberMap = new LinkedHashMap<>();
        StringBuilder memberDesc = new StringBuilder();
        for (GroupMember m : members) {
            memberMap.put(m.getUserId(), m);
            memberDesc.append("- id=").append(m.getUserId())
                    .append(", name=").append(m.getFullName())
                    .append(", username=").append(m.getUsername()).append("\n");
        }

        String nowIso = ZonedDateTime.ofInstant(clock.instant(), zone).toOffsetDateTime().toString();
        String sysPrompt = """
                Bạn là trợ lý trích xuất công việc (Action Items) từ ghi chú cuộc họp tiếng Việt.
                Trích xuất tối đa 10 công việc cụ thể. Với mỗi công việc:
                - title: ngắn gọn <= 120 ký tự
                - description: chi tiết bối cảnh nếu có (hoặc chuỗi rỗng)
                - priority: LOW | MEDIUM | HIGH | URGENT
                - dueAt: chuỗi ISO-8601 có offset (vd 2026-12-30T17:00:00+07:00) nếu ghi chú có nhắc hạn, ngược lại null
                - suggestedAssigneeId: số nguyên ID thành viên nếu khớp chính xác danh sách cung cấp, ngược lại null
                Chỉ trả JSON theo schema.
                """;
        String userPrompt = "Thời điểm hiện tại: " + nowIso + " (múi giờ " + zone + ")\n"
                + "Cuộc họp: " + ev.getTitle() + "\n"
                + (members.isEmpty() ? "Phạm vi: Lịch cá nhân\n" : "Danh sách thành viên nhóm:\n" + memberDesc)
                + "\nGhi chú cuộc họp:\n" + cleanNotes;

        JsonObject schema = buildActionItemsSchema();
        List<String> warnings = new ArrayList<>();
        if (ev.getGroupId() != null && !canCreateGroupTasks) {
            warnings.add("Bạn đang có vai trò VIEWER nên chưa thể lưu công việc nhóm trực tiếp.");
        }

        try {
            JsonObject resp = geminiClient.generateStructuredJson(sysPrompt, userPrompt, schema);
            List<ActionItemDraft> items = new ArrayList<>();
            if (resp.has("items") && resp.get("items").isJsonArray()) {
                for (JsonElement el : resp.getAsJsonArray("items")) {
                    if (el == null || !el.isJsonObject()) continue;
                    JsonObject o = el.getAsJsonObject();
                    String t = getStr(o, "title");
                    if (t == null || t.isBlank()) continue;
                    t = t.trim();
                    if (t.length() > 150) t = t.substring(0, 150);

                    String desc = getStr(o, "description");
                    String priRaw = getStr(o, "priority");
                    String priority = TaskPriority.MEDIUM.name();
                    if (priRaw != null) {
                        try {
                            priority = TaskPriority.valueOf(priRaw.trim().toUpperCase(Locale.ROOT)).name();
                        } catch (IllegalArgumentException ignored) {
                            priority = TaskPriority.MEDIUM.name();
                        }
                    }
                    String dueRaw = getStr(o, "dueAt");
                    String dueAt = null;
                    if (dueRaw != null && !dueRaw.isBlank()) {
                        try {
                            dueAt = OffsetDateTime.parse(dueRaw.trim()).toString();
                        } catch (DateTimeParseException ignored) {
                            warnings.add("Bỏ qua hạn không hợp lệ cho việc: " + t);
                        }
                    }

                    Long assigneeId = null;
                    String assigneeName = null;
                    if (ev.getGroupId() == null) {
                        assigneeId = actorId;
                    } else if (o.has("suggestedAssigneeId") && !o.get("suggestedAssigneeId").isJsonNull()) {
                        try {
                            long candId = o.get("suggestedAssigneeId").getAsLong();
                            GroupMember matched = memberMap.get(candId);
                            if (matched != null) {
                                assigneeId = matched.getUserId();
                                assigneeName = matched.getFullName();
                            }
                        } catch (RuntimeException ignored) {
                            // ignore invalid id
                        }
                    }
                    items.add(new ActionItemDraft(t, desc, priority, dueAt, assigneeId, assigneeName));
                    if (items.size() >= 10) break;
                }
            }
            return new ActionItemsResponse(ev.getId(), ev.getGroupId(), canCreateGroupTasks, items, warnings);
        } catch (GeminiClientException e) {
            throw new ServiceException(
                    e.getKind() == GeminiClientException.Kind.RATE_LIMITED ? ErrorCode.RATE_LIMITED : ErrorCode.AI_UNAVAILABLE,
                    e.getMessage(), e);
        }
    }

    private BriefingResponse callGeminiBriefing(
            String range,
            ZoneId zone,
            ZonedDateTime nowZ,
            List<Event> events,
            List<Task> overdueTasks,
            List<Task> dueInRange,
            BriefingStats stats,
            BriefingResponse fallback) {
        StringBuilder data = new StringBuilder();
        data.append("Phạm vi: ").append(range.equals("WEEK") ? "7 ngày tới" : "Hôm nay")
                .append(" (thời điểm hiện tại: ").append(nowZ.format(SHORT_DT)).append(" ").append(zone).append(")\n");
        data.append("Thống kê: ").append(stats.eventCount()).append(" sự kiện (")
                .append(stats.totalMeetingMinutes()).append(" phút họp), ")
                .append(stats.conflictCount()).append(" cặp trùng giờ, ")
                .append(stats.overdueTaskCount()).append(" việc quá hạn, ")
                .append(stats.dueTaskCount()).append(" việc sắp đến hạn.\n");

        if (!events.isEmpty()) {
            data.append("Sự kiện:\n");
            for (int i = 0; i < Math.min(events.size(), 15); i++) {
                Event e = events.get(i);
                data.append("- ").append(e.getStartTime().atZoneSameInstant(zone).format(SHORT_DT))
                        .append(" → ").append(e.getEndTime().atZoneSameInstant(zone).format(DateTimeFormatter.ofPattern("HH:mm")))
                        .append(": ").append(e.getTitle());
                if (e.getGroupName() != null) data.append(" [").append(e.getGroupName()).append("]");
                data.append("\n");
            }
        }
        if (!overdueTasks.isEmpty()) {
            data.append("Công việc quá hạn:\n");
            for (int i = 0; i < Math.min(overdueTasks.size(), 10); i++) {
                Task t = overdueTasks.get(i);
                data.append("- [").append(t.getPriority()).append("] ").append(t.getTitle()).append("\n");
            }
        }
        if (!dueInRange.isEmpty()) {
            data.append("Công việc sắp đến hạn:\n");
            for (int i = 0; i < Math.min(dueInRange.size(), 10); i++) {
                Task t = dueInRange.get(i);
                data.append("- [").append(t.getPriority()).append("] ").append(t.getTitle())
                        .append(" (hạn ").append(t.getDueAt().atZoneSameInstant(zone).format(SHORT_DT)).append(")\n");
            }
        }

        String sysPrompt = """
                Bạn là trợ lý điều phối lịch trình tiếng Việt ngắn gọn, thực tế và truyền cảm hứng.
                Dựa vào dữ liệu lịch và công việc, trả về JSON gồm:
                - headline: 1 câu tiêu đề ngắn (<= 90 ký tự)
                - summary: 2-3 câu tóm tắt bức tranh thời gian & gợi ý sắp xếp
                - topPriorities: mảng 2-5 việc/lịch ưu tiên nhất
                - warnings: mảng cảnh báo xung đột giờ hoặc quá tải (có thể rỗng)
                """;
        JsonObject schema = new JsonObject();
        schema.addProperty("type", "OBJECT");
        JsonObject props = new JsonObject();
        JsonObject str = new JsonObject();
        str.addProperty("type", "STRING");
        JsonObject arrStr = new JsonObject();
        arrStr.addProperty("type", "ARRAY");
        arrStr.add("items", str);
        props.add("headline", str);
        props.add("summary", str);
        props.add("topPriorities", arrStr);
        props.add("warnings", arrStr);
        schema.add("properties", props);
        JsonArray req = new JsonArray();
        req.add("headline");
        req.add("summary");
        req.add("topPriorities");
        req.add("warnings");
        schema.add("required", req);

        JsonObject resp = geminiClient.generateStructuredJson(sysPrompt, data.toString(), schema);
        String headline = getStr(resp, "headline");
        String summary = getStr(resp, "summary");
        List<String> priorities = getStrList(resp, "topPriorities", 5);
        List<String> warnings = getStrList(resp, "warnings", 5);
        return new BriefingResponse(
                range,
                "GEMINI",
                (headline != null && !headline.isBlank()) ? headline : fallback.headline(),
                (summary != null && !summary.isBlank()) ? summary : fallback.summary(),
                priorities.isEmpty() ? fallback.topPriorities() : priorities,
                warnings,
                stats);
    }

    private BriefingResponse buildLocalBriefing(
            String range,
            ZoneId zone,
            List<Event> events,
            List<Task> overdueTasks,
            List<Task> dueInRange,
            BriefingStats stats) {
        String label = range.equals("WEEK") ? "7 ngày tới" : "hôm nay";
        double hours = Math.round((stats.totalMeetingMinutes() / 60.0) * 10.0) / 10.0;
        String headline;
        if (events.isEmpty() && overdueTasks.isEmpty() && dueInRange.isEmpty()) {
            headline = "Lịch trình " + label + " rất thoáng đãng";
        } else if (stats.overdueTaskCount() > 0 || stats.conflictCount() > 0) {
            headline = "Cần chú ý: " + stats.overdueTaskCount() + " việc quá hạn, " + stats.conflictCount() + " xung đột giờ";
        } else {
            headline = stats.eventCount() + " sự kiện (" + hours + "h) và " + stats.dueTaskCount() + " việc đến hạn " + label;
        }

        String summary = String.format(
                "Trong %s bạn có %d sự kiện (tổng %.1f giờ), %d công việc đến hạn và %d việc quá hạn đang mở.",
                label, stats.eventCount(), hours, stats.dueTaskCount(), stats.overdueTaskCount());

        List<String> priorities = new ArrayList<>();
        for (Task t : overdueTasks) {
            if (priorities.size() >= 3) break;
            priorities.add("Xử lý ngay việc quá hạn: " + t.getTitle());
        }
        for (Event e : events) {
            if (priorities.size() >= 5) break;
            priorities.add("Cuộc họp " + e.getStartTime().atZoneSameInstant(zone).format(SHORT_DT) + ": " + e.getTitle());
        }
        for (Task t : dueInRange) {
            if (priorities.size() >= 5) break;
            priorities.add("Hoàn thành hạn " + t.getDueAt().atZoneSameInstant(zone).format(SHORT_DT) + ": " + t.getTitle());
        }

        List<String> warnings = new ArrayList<>();
        if (stats.conflictCount() > 0) {
            warnings.add("Phát hiện " + stats.conflictCount() + " cặp sự kiện chồng chéo thời gian.");
        }
        if (stats.overdueTaskCount() > 0) {
            warnings.add("Có " + stats.overdueTaskCount() + " công việc đã quá hạn chưa hoàn thành.");
        }
        if (range.equals("TODAY") && stats.totalMeetingMinutes() >= 300) {
            warnings.add("Hôm nay bạn có hơn 5 giờ họp — nhớ dành khoảng nghỉ giữa các buổi.");
        }

        return new BriefingResponse(range, "LOCAL_SMART", headline, summary, priorities, warnings, stats);
    }

    private static JsonObject buildActionItemsSchema() {
        JsonObject schema = new JsonObject();
        schema.addProperty("type", "OBJECT");
        JsonObject itemObj = new JsonObject();
        itemObj.addProperty("type", "OBJECT");
        JsonObject itemProps = new JsonObject();
        JsonObject str = new JsonObject();
        str.addProperty("type", "STRING");
        JsonObject nullableStr = new JsonObject();
        nullableStr.addProperty("type", "STRING");
        nullableStr.addProperty("nullable", true);
        JsonObject nullableInt = new JsonObject();
        nullableInt.addProperty("type", "INTEGER");
        nullableInt.addProperty("nullable", true);
        itemProps.add("title", str);
        itemProps.add("description", str);
        itemProps.add("priority", str);
        itemProps.add("dueAt", nullableStr);
        itemProps.add("suggestedAssigneeId", nullableInt);
        itemObj.add("properties", itemProps);
        JsonArray itemReq = new JsonArray();
        itemReq.add("title");
        itemReq.add("priority");
        itemObj.add("required", itemReq);

        JsonObject itemsArr = new JsonObject();
        itemsArr.addProperty("type", "ARRAY");
        itemsArr.add("items", itemObj);
        JsonObject rootProps = new JsonObject();
        rootProps.add("items", itemsArr);
        schema.add("properties", rootProps);
        JsonArray req = new JsonArray();
        req.add("items");
        schema.add("required", req);
        return schema;
    }

    private static String getStr(JsonObject obj, String key) {
        if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) {
            return null;
        }
        return obj.get(key).getAsString();
    }

    private static List<String> getStrList(JsonObject obj, String key, int max) {
        List<String> out = new ArrayList<>();
        if (obj == null || !obj.has(key) || !obj.get(key).isJsonArray()) {
            return out;
        }
        for (JsonElement el : obj.getAsJsonArray(key)) {
            if (el != null && !el.isJsonNull()) {
                String s = el.getAsString().trim();
                if (!s.isEmpty()) {
                    out.add(s);
                }
                if (out.size() >= max) break;
            }
        }
        return out;
    }
}
