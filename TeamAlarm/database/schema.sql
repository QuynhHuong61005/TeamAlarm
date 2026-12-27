-- ============================================================================
-- Dự án: TeamAlarm - Hệ thống Đặt Lịch & Nhắc Nhở Thời Gian Thực Cho Nhóm
-- Hệ quản trị CSDL: PostgreSQL (Database: group_scheduler_db) - Chuẩn 3NF
-- Script an toàn (Idempotent): chỉ tạo bảng/chỉ mục nếu chưa tồn tại.
-- ============================================================================

-- 1. Bảng users: Tài khoản người dùng (mặc định ACTIVE khi đăng ký)
CREATE TABLE IF NOT EXISTS users (
    id            BIGSERIAL    PRIMARY KEY,
    username      VARCHAR(50)  NOT NULL UNIQUE,
    email         VARCHAR(100) NOT NULL UNIQUE,
    password_hash VARCHAR(255) NOT NULL,
    full_name     VARCHAR(100) NOT NULL,
    avatar_url    TEXT         NULL,
    system_role   VARCHAR(20)  NOT NULL DEFAULT 'USER'
        CONSTRAINT chk_users_system_role CHECK (system_role IN ('SUPER_ADMIN', 'USER')),
    status        VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE'
        CONSTRAINT chk_users_status CHECK (status IN ('PENDING', 'ACTIVE', 'LOCKED')),
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

-- 2. Bảng group_roles: Danh mục 4 cấp vai trò & quyền hạn trong nhóm (Chuẩn 3NF)
CREATE TABLE IF NOT EXISTS group_roles (
    code               VARCHAR(20) PRIMARY KEY,
    name               VARCHAR(50) NOT NULL,
    description        TEXT        NULL,
    can_manage_group   BOOLEAN     NOT NULL DEFAULT FALSE,
    can_manage_members BOOLEAN     NOT NULL DEFAULT FALSE,
    can_create_event   BOOLEAN     NOT NULL DEFAULT FALSE,
    can_edit_any_event BOOLEAN     NOT NULL DEFAULT FALSE
);

-- Đảm bảo 4 cấp vai trò chuẩn luôn tồn tại
INSERT INTO group_roles (code, name, description, can_manage_group, can_manage_members, can_create_event, can_edit_any_event)
VALUES
    ('OWNER',  'Chủ nhóm',       'Toàn quyền quản lý nhóm, xóa nhóm, quản lý thành viên và sửa/xóa mọi lịch nhóm', TRUE,  TRUE,  TRUE,  TRUE),
    ('ADMIN',  'Phó nhóm',       'Quản lý thành viên và tạo/sửa/xóa mọi lịch nhóm, nhưng không được xóa nhóm',     FALSE, TRUE,  TRUE,  TRUE),
    ('EDITOR', 'Biên tập viên',  'Được tạo lịch nhóm mới và chỉnh sửa/xóa lịch do chính mình tạo',                 FALSE, FALSE, TRUE,  FALSE),
    ('VIEWER', 'Người xem',      'Chỉ xem lịch nhóm và phản hồi trạng thái tham gia (RSVP)',                       FALSE, FALSE, FALSE, FALSE)
ON CONFLICT (code) DO UPDATE SET
    name               = EXCLUDED.name,
    description        = EXCLUDED.description,
    can_manage_group   = EXCLUDED.can_manage_group,
    can_manage_members = EXCLUDED.can_manage_members,
    can_create_event   = EXCLUDED.can_create_event,
    can_edit_any_event = EXCLUDED.can_edit_any_event;

-- 3. Bảng groups: Thông tin nhóm làm việc / lớp học / dự án
CREATE TABLE IF NOT EXISTS groups (
    id          BIGSERIAL    PRIMARY KEY,
    name        VARCHAR(100) NOT NULL,
    description TEXT         NULL,
    created_by  BIGINT       NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    updated_at  TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_groups_created_by ON groups (created_by);

-- 4. Bảng group_members: Thành viên chính thức & vai trò trong nhóm
CREATE TABLE IF NOT EXISTS group_members (
    group_id  BIGINT      NOT NULL REFERENCES groups(id) ON DELETE CASCADE,
    user_id   BIGINT      NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    role_code VARCHAR(20) NOT NULL DEFAULT 'EDITOR' REFERENCES group_roles(code) ON DELETE RESTRICT,
    joined_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (group_id, user_id)
);

CREATE INDEX IF NOT EXISTS idx_group_members_user_id ON group_members (user_id);

-- Mỗi nhóm chỉ có tối đa 1 OWNER duy nhất ở tầng CSDL
CREATE UNIQUE INDEX IF NOT EXISTS uq_group_single_owner
    ON group_members (group_id)
    WHERE role_code = 'OWNER';

-- 5. Bảng group_invitations: Lời mời tham gia nhóm
CREATE TABLE IF NOT EXISTS group_invitations (
    id            BIGSERIAL   PRIMARY KEY,
    group_id      BIGINT      NOT NULL REFERENCES groups(id) ON DELETE CASCADE,
    inviter_id    BIGINT      NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    invitee_id    BIGINT      NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    intended_role VARCHAR(20) NOT NULL DEFAULT 'EDITOR' REFERENCES group_roles(code) ON DELETE RESTRICT,
    status        VARCHAR(20) NOT NULL DEFAULT 'PENDING'
        CONSTRAINT chk_group_invitations_status CHECK (status IN ('PENDING', 'ACCEPTED', 'REJECTED', 'CANCELLED')),
    created_at    TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    responded_at  TIMESTAMPTZ NULL,
    CONSTRAINT chk_group_invitations_not_self CHECK (inviter_id <> invitee_id)
);

CREATE INDEX IF NOT EXISTS idx_group_invitations_invitee_status ON group_invitations (invitee_id, status);
CREATE INDEX IF NOT EXISTS idx_group_invitations_group_status   ON group_invitations (group_id, status);

CREATE UNIQUE INDEX IF NOT EXISTS uq_group_invitations_pending
    ON group_invitations (group_id, invitee_id)
    WHERE status = 'PENDING';

-- 6. Bảng events: Lịch cá nhân (group_id IS NULL) & Lịch nhóm (group_id IS NOT NULL)
CREATE TABLE IF NOT EXISTS events (
    id          BIGSERIAL    PRIMARY KEY,
    group_id    BIGINT       NULL REFERENCES groups(id) ON DELETE CASCADE,
    created_by  BIGINT       NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    title       VARCHAR(150) NOT NULL,
    description TEXT         NULL,
    location    VARCHAR(150) NULL,
    meeting_url TEXT         NULL,
    color       VARCHAR(20)  NOT NULL DEFAULT '#3B82F6',
    start_time  TIMESTAMPTZ  NOT NULL,
    end_time    TIMESTAMPTZ  NOT NULL,
    status      VARCHAR(20)  NOT NULL DEFAULT 'SCHEDULED'
        CONSTRAINT chk_events_status CHECK (status IN ('SCHEDULED', 'CANCELLED', 'COMPLETED')),
    recurrence_rule           TEXT         NULL,
    recurrence_until          TIMESTAMPTZ  NULL,
    recurrence_timezone       VARCHAR(64)  NULL,
    parent_event_id           BIGINT       NULL REFERENCES events(id) ON DELETE CASCADE,
    recurrence_instance_start TIMESTAMPTZ  NULL,
    version     BIGINT       NOT NULL DEFAULT 1,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    updated_at  TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_events_time_order CHECK (end_time >= start_time),
    CONSTRAINT chk_events_recurrence_shape CHECK (
        (parent_event_id IS NULL AND recurrence_instance_start IS NULL)
        OR (parent_event_id IS NOT NULL AND recurrence_instance_start IS NOT NULL AND recurrence_rule IS NULL)
    )
);

CREATE INDEX IF NOT EXISTS idx_events_group_start    ON events (group_id, start_time);
CREATE INDEX IF NOT EXISTS idx_events_personal_start ON events (created_by, start_time) WHERE group_id IS NULL;
CREATE INDEX IF NOT EXISTS idx_events_updated_at     ON events (updated_at);
CREATE UNIQUE INDEX IF NOT EXISTS uq_events_parent_instance
    ON events (parent_event_id, recurrence_instance_start)
    WHERE parent_event_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_events_parent_id
    ON events (parent_event_id)
    WHERE parent_event_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_events_recurrence_master
    ON events (group_id, start_time)
    WHERE recurrence_rule IS NOT NULL AND parent_event_id IS NULL;
CREATE INDEX IF NOT EXISTS idx_events_personal_recurrence_master
    ON events (created_by, start_time)
    WHERE group_id IS NULL AND recurrence_rule IS NOT NULL AND parent_event_id IS NULL;

-- 7. Bảng event_participants: Người tham gia sự kiện & trạng thái RSVP
CREATE TABLE IF NOT EXISTS event_participants (
    event_id     BIGINT      NOT NULL REFERENCES events(id) ON DELETE CASCADE,
    user_id      BIGINT      NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    rsvp_status  VARCHAR(20) NOT NULL DEFAULT 'PENDING'
        CONSTRAINT chk_event_participants_rsvp CHECK (rsvp_status IN ('PENDING', 'ACCEPTED', 'DECLINED', 'TENTATIVE')),
    responded_at TIMESTAMPTZ NULL,
    PRIMARY KEY (event_id, user_id)
);

CREATE INDEX IF NOT EXISTS idx_event_participants_user ON event_participants (user_id, rsvp_status);

-- 8. Bảng event_reminders: Cấu hình mốc nhắc nhở (hỗ trợ WEBSOCKET, EMAIL, BOTH)
CREATE TABLE IF NOT EXISTS event_reminders (
    id                    BIGSERIAL   PRIMARY KEY,
    event_id              BIGINT      NOT NULL REFERENCES events(id) ON DELETE CASCADE,
    remind_before_minutes INT         NOT NULL CONSTRAINT chk_reminders_minutes CHECK (remind_before_minutes >= 0),
    remind_at             TIMESTAMPTZ NOT NULL,
    channel               VARCHAR(20) NOT NULL DEFAULT 'WEBSOCKET'
        CONSTRAINT chk_reminders_channel CHECK (channel IN ('WEBSOCKET', 'EMAIL', 'BOTH')),
    status                VARCHAR(20) NOT NULL DEFAULT 'PENDING'
        CONSTRAINT chk_reminders_status CHECK (status IN ('PENDING', 'SENT', 'CANCELLED')),
    sent_at               TIMESTAMPTZ NULL,
    CONSTRAINT uq_event_reminder_slot UNIQUE (event_id, remind_before_minutes, channel)
);

CREATE INDEX IF NOT EXISTS idx_event_reminders_pending_due
    ON event_reminders (remind_at)
    WHERE status = 'PENDING';

CREATE INDEX IF NOT EXISTS idx_event_reminders_event_id ON event_reminders (event_id);

-- 9. Bảng notifications: Lịch sử thông báo & trạng thái truyền tải realtime
CREATE TABLE IF NOT EXISTS notifications (
    id           BIGSERIAL    PRIMARY KEY,
    user_id      BIGINT       NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    event_id     BIGINT       NULL REFERENCES events(id) ON DELETE SET NULL,
    reminder_id  BIGINT       NULL REFERENCES event_reminders(id) ON DELETE SET NULL,
    type         VARCHAR(30)  NOT NULL DEFAULT 'REMINDER'
        CONSTRAINT chk_notifications_type CHECK (
            type IN (
                'REMINDER', 'ALARM_PING',
                'EVENT_CREATED', 'EVENT_UPDATED', 'EVENT_CANCELLED',
                'GROUP_INVITE', 'ROLE_CHANGED',
                'POLL_CREATED', 'POLL_CLOSED', 'POLL_FINALIZED',
                'TASK_ASSIGNED', 'TASK_UPDATED', 'TASK_COMPLETED',
                'TASK_REMINDER', 'TASK_OVERDUE', 'TASK_PING', 'TASK_UNASSIGNED',
                'SYSTEM'
            )
        ),
    title        VARCHAR(150) NOT NULL,
    message      TEXT         NOT NULL,
    is_delivered BOOLEAN      NOT NULL DEFAULT FALSE,
    is_read      BOOLEAN      NOT NULL DEFAULT FALSE,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_notifications_undelivered
    ON notifications (user_id, created_at)
    WHERE is_delivered = FALSE;

CREATE INDEX IF NOT EXISTS idx_notifications_unread
    ON notifications (user_id, created_at DESC)
    WHERE is_read = FALSE;

CREATE INDEX IF NOT EXISTS idx_notifications_event_id ON notifications (event_id);

-- 10. Bảng alarm_firings: Phiên nổ chuông thực tế theo từng buổi sự kiện
CREATE TABLE IF NOT EXISTS alarm_firings (
    id                    BIGSERIAL   PRIMARY KEY,
    event_id              BIGINT      NOT NULL REFERENCES events(id) ON DELETE CASCADE,
    reminder_id           BIGINT      NULL REFERENCES event_reminders(id) ON DELETE SET NULL,
    occurrence_start      TIMESTAMPTZ NOT NULL,
    occurrence_end        TIMESTAMPTZ NOT NULL,
    remind_before_minutes INT         NOT NULL CONSTRAINT chk_alarm_firings_minutes CHECK (remind_before_minutes >= 0),
    status                VARCHAR(20) NOT NULL DEFAULT 'ACTIVE'
        CONSTRAINT chk_alarm_firings_status CHECK (status IN ('ACTIVE', 'SUPERSEDED', 'CANCELLED', 'COMPLETED')),
    fired_at              TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_alarm_firings_occ_order CHECK (occurrence_end >= occurrence_start)
);

CREATE INDEX IF NOT EXISTS idx_alarm_firings_event_occ
    ON alarm_firings (event_id, occurrence_start, fired_at DESC);

CREATE INDEX IF NOT EXISTS idx_alarm_firings_active
    ON alarm_firings (event_id)
    WHERE status = 'ACTIVE';

-- 11. Bảng alarm_recipient_states: Trạng thái điểm danh / Snooze / Ping của từng người nhận
CREATE TABLE IF NOT EXISTS alarm_recipient_states (
    firing_id      BIGINT      NOT NULL REFERENCES alarm_firings(id) ON DELETE CASCADE,
    user_id        BIGINT      NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    state          VARCHAR(20) NOT NULL DEFAULT 'PENDING'
        CONSTRAINT chk_alarm_recipient_state CHECK (state IN ('PENDING', 'SNOOZED', 'ACKED', 'SUPERSEDED')),
    snooze_until   TIMESTAMPTZ NULL,
    snooze_minutes INT         NULL,
    snooze_count   INT         NOT NULL DEFAULT 0,
    acked_at       TIMESTAMPTZ NULL,
    last_pinged_at TIMESTAMPTZ NULL,
    last_pinged_by BIGINT      NULL REFERENCES users(id) ON DELETE SET NULL,
    ping_count     INT         NOT NULL DEFAULT 0,
    updated_at     TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (firing_id, user_id)
);

CREATE INDEX IF NOT EXISTS idx_alarm_recipients_snoozed_due
    ON alarm_recipient_states (snooze_until)
    WHERE state = 'SNOOZED';

CREATE INDEX IF NOT EXISTS idx_alarm_recipients_user_pending
    ON alarm_recipient_states (user_id)
    WHERE state = 'PENDING';

-- 12. Bảng meeting_polls: Khảo sát bình chọn khung giờ họp nhóm
CREATE TABLE IF NOT EXISTS meeting_polls (
    id                  BIGSERIAL    PRIMARY KEY,
    group_id            BIGINT       NOT NULL REFERENCES groups(id) ON DELETE CASCADE,
    created_by          BIGINT       NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    title               VARCHAR(150) NOT NULL,
    description         TEXT         NULL,
    location            VARCHAR(150) NULL,
    meeting_url         TEXT         NULL,
    color               VARCHAR(20)  NOT NULL DEFAULT '#2563EB',
    duration_minutes    INT          NOT NULL
        CONSTRAINT chk_polls_duration CHECK (duration_minutes >= 15 AND duration_minutes <= 1440),
    deadline_at         TIMESTAMPTZ  NULL,
    status              VARCHAR(20)  NOT NULL DEFAULT 'OPEN'
        CONSTRAINT chk_polls_status CHECK (status IN ('OPEN', 'CLOSED', 'FINALIZED')),
    finalized_option_id BIGINT       NULL,
    finalized_event_id  BIGINT       NULL REFERENCES events(id) ON DELETE SET NULL,
    finalized_by        BIGINT       NULL REFERENCES users(id) ON DELETE SET NULL,
    finalized_at        TIMESTAMPTZ  NULL,
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    updated_at          TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_meeting_polls_group_status
    ON meeting_polls (group_id, status, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_meeting_polls_open_deadline
    ON meeting_polls (deadline_at)
    WHERE status = 'OPEN' AND deadline_at IS NOT NULL;

-- 13. Bảng meeting_poll_options: Các khung giờ ứng viên của một Poll
CREATE TABLE IF NOT EXISTS meeting_poll_options (
    id         BIGSERIAL   PRIMARY KEY,
    poll_id    BIGINT      NOT NULL REFERENCES meeting_polls(id) ON DELETE CASCADE,
    start_time TIMESTAMPTZ NOT NULL,
    end_time   TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_poll_options_time_order CHECK (end_time > start_time),
    CONSTRAINT uq_poll_option_slot UNIQUE (poll_id, start_time, end_time)
);

CREATE INDEX IF NOT EXISTS idx_meeting_poll_options_poll_start
    ON meeting_poll_options (poll_id, start_time ASC);

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'fk_meeting_polls_finalized_option'
    ) THEN
        ALTER TABLE meeting_polls
            ADD CONSTRAINT fk_meeting_polls_finalized_option
            FOREIGN KEY (finalized_option_id) REFERENCES meeting_poll_options(id) ON DELETE SET NULL;
    END IF;
END $$;

-- 14. Bảng meeting_poll_votes: Phiếu bầu 3 mức của thành viên trên từng khung giờ
CREATE TABLE IF NOT EXISTS meeting_poll_votes (
    option_id  BIGINT      NOT NULL REFERENCES meeting_poll_options(id) ON DELETE CASCADE,
    user_id    BIGINT      NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    vote_value VARCHAR(15) NOT NULL
        CONSTRAINT chk_poll_vote_value CHECK (vote_value IN ('YES', 'IF_NEEDED', 'NO')),
    voted_at   TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (option_id, user_id)
);

CREATE INDEX IF NOT EXISTS idx_meeting_poll_votes_user ON meeting_poll_votes (user_id);

-- 15. Bảng tasks: Công việc cá nhân/nhóm, Action Items gắn Sự kiện & Time-blocking
CREATE TABLE IF NOT EXISTS tasks (
    id                  BIGSERIAL    PRIMARY KEY,
    group_id            BIGINT       NULL REFERENCES groups(id) ON DELETE CASCADE,
    event_id            BIGINT       NULL REFERENCES events(id) ON DELETE SET NULL,
    scheduled_event_id  BIGINT       NULL REFERENCES events(id) ON DELETE SET NULL,
    created_by          BIGINT       NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    assignee_id         BIGINT       NULL REFERENCES users(id) ON DELETE SET NULL,
    title               VARCHAR(150) NOT NULL,
    description         TEXT         NULL,
    priority            VARCHAR(15)  NOT NULL DEFAULT 'MEDIUM'
        CONSTRAINT chk_tasks_priority CHECK (priority IN ('LOW', 'MEDIUM', 'HIGH', 'URGENT')),
    status              VARCHAR(20)  NOT NULL DEFAULT 'TODO'
        CONSTRAINT chk_tasks_status CHECK (status IN ('TODO', 'IN_PROGRESS', 'DONE', 'CANCELLED')),
    due_at              TIMESTAMPTZ  NULL,
    completed_at        TIMESTAMPTZ  NULL,
    completed_by        BIGINT       NULL REFERENCES users(id) ON DELETE SET NULL,
    overdue_notified_at TIMESTAMPTZ  NULL,
    version             BIGINT       NOT NULL DEFAULT 1,
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    updated_at          TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_tasks_personal_assignee CHECK (
        group_id IS NOT NULL OR assignee_id = created_by
    )
);

CREATE INDEX IF NOT EXISTS idx_tasks_group_status
    ON tasks (group_id, status, due_at);
CREATE INDEX IF NOT EXISTS idx_tasks_assignee_status
    ON tasks (assignee_id, status, due_at);
CREATE INDEX IF NOT EXISTS idx_tasks_personal_due
    ON tasks (created_by, due_at)
    WHERE group_id IS NULL;
CREATE INDEX IF NOT EXISTS idx_tasks_event_id
    ON tasks (event_id)
    WHERE event_id IS NOT NULL;
CREATE UNIQUE INDEX IF NOT EXISTS uq_tasks_scheduled_event
    ON tasks (scheduled_event_id)
    WHERE scheduled_event_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_tasks_overdue_scan
    ON tasks (due_at)
    WHERE due_at IS NOT NULL AND overdue_notified_at IS NULL AND status IN ('TODO', 'IN_PROGRESS');

-- 16. Bảng task_checklist_items: Việc con nhẹ (Sub-checklist) của một Task
CREATE TABLE IF NOT EXISTS task_checklist_items (
    id           BIGSERIAL    PRIMARY KEY,
    task_id      BIGINT       NOT NULL REFERENCES tasks(id) ON DELETE CASCADE,
    title        VARCHAR(200) NOT NULL,
    is_completed BOOLEAN      NOT NULL DEFAULT FALSE,
    sort_order   INT          NOT NULL DEFAULT 0,
    completed_by BIGINT       NULL REFERENCES users(id) ON DELETE SET NULL,
    completed_at TIMESTAMPTZ  NULL,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    updated_at   TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_task_checklist_task_order
    ON task_checklist_items (task_id, sort_order ASC, id ASC);

-- 17. Bảng task_reminders: Mốc nhắc trước deadline cho Task
CREATE TABLE IF NOT EXISTS task_reminders (
    id                    BIGSERIAL   PRIMARY KEY,
    task_id               BIGINT      NOT NULL REFERENCES tasks(id) ON DELETE CASCADE,
    remind_before_minutes INT         NOT NULL CONSTRAINT chk_task_reminders_minutes CHECK (remind_before_minutes >= 0),
    remind_at             TIMESTAMPTZ NOT NULL,
    channel               VARCHAR(20) NOT NULL DEFAULT 'WEBSOCKET'
        CONSTRAINT chk_task_reminders_channel CHECK (channel IN ('WEBSOCKET', 'EMAIL', 'BOTH')),
    status                VARCHAR(20) NOT NULL DEFAULT 'PENDING'
        CONSTRAINT chk_task_reminders_status CHECK (status IN ('PENDING', 'SENT', 'CANCELLED')),
    sent_at               TIMESTAMPTZ NULL,
    CONSTRAINT uq_task_reminder_slot UNIQUE (task_id, remind_before_minutes, channel)
);

CREATE INDEX IF NOT EXISTS idx_task_reminders_pending_due
    ON task_reminders (remind_at)
    WHERE status = 'PENDING';
CREATE INDEX IF NOT EXISTS idx_task_reminders_task_id
    ON task_reminders (task_id);

-- 18. Bảng task_alarm_firings: Phiên nổ chuông deadline / quá hạn / ping cho Task
CREATE TABLE IF NOT EXISTS task_alarm_firings (
    id                    BIGSERIAL   PRIMARY KEY,
    task_id               BIGINT      NOT NULL REFERENCES tasks(id) ON DELETE CASCADE,
    task_reminder_id      BIGINT      NULL REFERENCES task_reminders(id) ON DELETE SET NULL,
    trigger_kind          VARCHAR(20) NOT NULL
        CONSTRAINT chk_task_alarm_trigger_kind CHECK (trigger_kind IN ('REMINDER', 'OVERDUE', 'PING')),
    due_at_snapshot       TIMESTAMPTZ NULL,
    remind_before_minutes INT         NOT NULL DEFAULT 0 CONSTRAINT chk_task_alarm_minutes CHECK (remind_before_minutes >= 0),
    status                VARCHAR(20) NOT NULL DEFAULT 'ACTIVE'
        CONSTRAINT chk_task_alarm_status CHECK (status IN ('ACTIVE', 'SUPERSEDED', 'CANCELLED', 'COMPLETED')),
    fired_at              TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_task_alarm_firings_task_active
    ON task_alarm_firings (task_id)
    WHERE status = 'ACTIVE';

-- 19. Bảng task_alarm_recipient_states: Trạng thái ACK / Snooze / Ping của người nhận báo thức Task
CREATE TABLE IF NOT EXISTS task_alarm_recipient_states (
    firing_id      BIGINT      NOT NULL REFERENCES task_alarm_firings(id) ON DELETE CASCADE,
    user_id        BIGINT      NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    state          VARCHAR(20) NOT NULL DEFAULT 'PENDING'
        CONSTRAINT chk_task_alarm_recipient_state CHECK (state IN ('PENDING', 'SNOOZED', 'ACKED', 'SUPERSEDED')),
    snooze_until   TIMESTAMPTZ NULL,
    snooze_minutes INT         NULL,
    snooze_count   INT         NOT NULL DEFAULT 0,
    acked_at       TIMESTAMPTZ NULL,
    last_pinged_at TIMESTAMPTZ NULL,
    last_pinged_by BIGINT      NULL REFERENCES users(id) ON DELETE SET NULL,
    ping_count     INT         NOT NULL DEFAULT 0,
    updated_at     TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (firing_id, user_id)
);

CREATE INDEX IF NOT EXISTS idx_task_alarm_recipients_snoozed_due
    ON task_alarm_recipient_states (snooze_until)
    WHERE state = 'SNOOZED';
CREATE INDEX IF NOT EXISTS idx_task_alarm_recipients_user_pending
    ON task_alarm_recipient_states (user_id)
    WHERE state = 'PENDING';

-- Mở rộng notifications hỗ trợ liên kết task_id (an toàn khi chạy lại trên DB cũ)
ALTER TABLE notifications
    ADD COLUMN IF NOT EXISTS task_id BIGINT NULL REFERENCES tasks(id) ON DELETE SET NULL;

CREATE INDEX IF NOT EXISTS idx_notifications_task_id
    ON notifications (task_id)
    WHERE task_id IS NOT NULL;

-- 20. Bảng password_reset_otps: Lưu mã OTP đặt lại mật khẩu dạng băm HMAC-SHA256
CREATE TABLE IF NOT EXISTS password_reset_otps (
    id           BIGSERIAL    PRIMARY KEY,
    user_id      BIGINT       NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    otp_hash     VARCHAR(128) NOT NULL,
    expires_at   TIMESTAMPTZ  NOT NULL,
    attempts     INT          NOT NULL DEFAULT 0 CONSTRAINT chk_pwd_reset_attempts CHECK (attempts >= 0),
    max_attempts INT          NOT NULL DEFAULT 5 CONSTRAINT chk_pwd_reset_max_attempts CHECK (max_attempts >= 1),
    used_at      TIMESTAMPTZ  NULL,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_password_reset_otps_user_active
    ON password_reset_otps (user_id, created_at DESC)
    WHERE used_at IS NULL;

-- 21. Bảng user_avatars: Lưu ảnh đại diện đã nén & resize (256x256) trực tiếp trong PostgreSQL
CREATE TABLE IF NOT EXISTS user_avatars (
    user_id      BIGINT      PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    content_type VARCHAR(50) NOT NULL,
    image_data   BYTEA       NOT NULL,
    size_bytes   INT         NOT NULL CONSTRAINT chk_user_avatars_size CHECK (size_bytes > 0),
    etag         VARCHAR(64) NOT NULL,
    updated_at   TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- 22. Bảng group_invite_links: Link & mã mời tham gia nhóm có hạn dùng, giới hạn lượt và thu hồi
CREATE TABLE IF NOT EXISTS group_invite_links (
    id            BIGSERIAL   PRIMARY KEY,
    group_id      BIGINT      NOT NULL REFERENCES groups(id) ON DELETE CASCADE,
    created_by    BIGINT      NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    code          VARCHAR(24) NOT NULL UNIQUE,
    intended_role VARCHAR(20) NOT NULL DEFAULT 'EDITOR' REFERENCES group_roles(code) ON DELETE RESTRICT
        CONSTRAINT chk_group_invite_links_role CHECK (intended_role IN ('ADMIN', 'EDITOR', 'VIEWER')),
    max_uses      INT         NULL CONSTRAINT chk_group_invite_links_max_uses CHECK (max_uses IS NULL OR max_uses >= 1),
    use_count     INT         NOT NULL DEFAULT 0 CONSTRAINT chk_group_invite_links_use_count CHECK (use_count >= 0),
    expires_at    TIMESTAMPTZ NULL,
    revoked_at    TIMESTAMPTZ NULL,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_group_invite_links_group_active
    ON group_invite_links (group_id, created_at DESC)
    WHERE revoked_at IS NULL;

-- 23. Bảng user_calendar_feeds: Secret iCal Feed URL đồng bộ Google/Apple Calendar
CREATE TABLE IF NOT EXISTS user_calendar_feeds (
    user_id          BIGINT      PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    feed_token       VARCHAR(96) NOT NULL UNIQUE,
    enabled          BOOLEAN     NOT NULL DEFAULT TRUE,
    include_personal BOOLEAN     NOT NULL DEFAULT TRUE,
    include_groups   BOOLEAN     NOT NULL DEFAULT TRUE,
    rotated_at       TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at       TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- 24. Bảng user_preferences: Tùy chỉnh chuông báo thức, DND và lọc thông báo đồng bộ đa thiết bị
CREATE TABLE IF NOT EXISTS user_preferences (
    user_id               BIGINT      PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    alarm_sound           VARCHAR(30) NOT NULL DEFAULT 'CHIME'
        CONSTRAINT chk_user_prefs_sound CHECK (alarm_sound IN ('CHIME', 'GENTLE', 'CLASSIC', 'URGENT', 'DIGITAL')),
    alarm_volume          INT         NOT NULL DEFAULT 80
        CONSTRAINT chk_user_prefs_volume CHECK (alarm_volume >= 0 AND alarm_volume <= 100),
    alarm_repeat          BOOLEAN     NOT NULL DEFAULT TRUE,
    dnd_enabled           BOOLEAN     NOT NULL DEFAULT FALSE,
    dnd_start_time        VARCHAR(5)  NOT NULL DEFAULT '22:00',
    dnd_end_time          VARCHAR(5)  NOT NULL DEFAULT '07:00',
    dnd_timezone          VARCHAR(64) NOT NULL DEFAULT 'Asia/Ho_Chi_Minh',
    dnd_allow_urgent_ping BOOLEAN     NOT NULL DEFAULT TRUE,
    notify_group_invite   BOOLEAN     NOT NULL DEFAULT TRUE,
    notify_poll           BOOLEAN     NOT NULL DEFAULT TRUE,
    notify_task           BOOLEAN     NOT NULL DEFAULT TRUE,
    notify_event_alarm    BOOLEAN     NOT NULL DEFAULT TRUE,
    updated_at            TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- ============================================================================
-- TRIGGER PL/pgSQL TỰ ĐỘNG CẬP NHẬT updated_at VÀ TĂNG version
-- ============================================================================
CREATE OR REPLACE FUNCTION fn_set_updated_at()
RETURNS TRIGGER AS $$
BEGIN
    NEW.updated_at = NOW();
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE OR REPLACE FUNCTION fn_events_before_update()
RETURNS TRIGGER AS $$
BEGIN
    NEW.updated_at = NOW();
    NEW.version = OLD.version + 1;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_users_updated_at ON users;
CREATE TRIGGER trg_users_updated_at
    BEFORE UPDATE ON users
    FOR EACH ROW EXECUTE FUNCTION fn_set_updated_at();

DROP TRIGGER IF EXISTS trg_groups_updated_at ON groups;
CREATE TRIGGER trg_groups_updated_at
    BEFORE UPDATE ON groups
    FOR EACH ROW EXECUTE FUNCTION fn_set_updated_at();

DROP TRIGGER IF EXISTS trg_events_before_update ON events;
CREATE TRIGGER trg_events_before_update
    BEFORE UPDATE ON events
    FOR EACH ROW EXECUTE FUNCTION fn_events_before_update();

DROP TRIGGER IF EXISTS trg_alarm_recipient_states_updated_at ON alarm_recipient_states;
CREATE TRIGGER trg_alarm_recipient_states_updated_at
    BEFORE UPDATE ON alarm_recipient_states
    FOR EACH ROW EXECUTE FUNCTION fn_set_updated_at();

DROP TRIGGER IF EXISTS trg_meeting_polls_updated_at ON meeting_polls;
CREATE TRIGGER trg_meeting_polls_updated_at
    BEFORE UPDATE ON meeting_polls
    FOR EACH ROW EXECUTE FUNCTION fn_set_updated_at();

DROP TRIGGER IF EXISTS trg_tasks_before_update ON tasks;
CREATE TRIGGER trg_tasks_before_update
    BEFORE UPDATE ON tasks
    FOR EACH ROW EXECUTE FUNCTION fn_events_before_update();

DROP TRIGGER IF EXISTS trg_task_checklist_items_updated_at ON task_checklist_items;
CREATE TRIGGER trg_task_checklist_items_updated_at
    BEFORE UPDATE ON task_checklist_items
    FOR EACH ROW EXECUTE FUNCTION fn_set_updated_at();

DROP TRIGGER IF EXISTS trg_task_alarm_recipient_states_updated_at ON task_alarm_recipient_states;
CREATE TRIGGER trg_task_alarm_recipient_states_updated_at
    BEFORE UPDATE ON task_alarm_recipient_states
    FOR EACH ROW EXECUTE FUNCTION fn_set_updated_at();

DROP TRIGGER IF EXISTS trg_user_avatars_updated_at ON user_avatars;
CREATE TRIGGER trg_user_avatars_updated_at
    BEFORE UPDATE ON user_avatars
    FOR EACH ROW EXECUTE FUNCTION fn_set_updated_at();

DROP TRIGGER IF EXISTS trg_user_calendar_feeds_updated_at ON user_calendar_feeds;
CREATE TRIGGER trg_user_calendar_feeds_updated_at
    BEFORE UPDATE ON user_calendar_feeds
    FOR EACH ROW EXECUTE FUNCTION fn_set_updated_at();

DROP TRIGGER IF EXISTS trg_user_preferences_updated_at ON user_preferences;
CREATE TRIGGER trg_user_preferences_updated_at
    BEFORE UPDATE ON user_preferences
    FOR EACH ROW EXECUTE FUNCTION fn_set_updated_at();
