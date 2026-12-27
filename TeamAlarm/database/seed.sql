-- ============================================================================
-- Dữ liệu mẫu (Seed Data) cho TeamAlarm trên database group_scheduler_db
-- Mật khẩu chung cho tất cả tài khoản mẫu: 123456
-- Hash BCrypt ($2a$10$) chuẩn của "123456":
--   $2a$10$N9qo8uLOickgx2ZMRZoMyeapvT9gqHHhU1pKuMj2cpskE48fM3Kwy
-- ============================================================================

-- 1. Tài khoản mẫu đại diện cho 4 cấp phân quyền trong nhóm
INSERT INTO users (username, email, password_hash, full_name, system_role, status)
VALUES
    ('alice', 'alice@teamalarm.local', '$2a$10$N9qo8uLOickgx2ZMRZoMyeapvT9gqHHhU1pKuMj2cpskE48fM3Kwy', 'Nguyễn Minh Anh', 'SUPER_ADMIN', 'ACTIVE'),
    ('bob',   'bob@teamalarm.local',   '$2a$10$N9qo8uLOickgx2ZMRZoMyeapvT9gqHHhU1pKuMj2cpskE48fM3Kwy', 'Trần Quốc Bảo',  'USER',        'ACTIVE'),
    ('carol', 'carol@teamalarm.local', '$2a$10$N9qo8uLOickgx2ZMRZoMyeapvT9gqHHhU1pKuMj2cpskE48fM3Kwy', 'Lê Thu Hà',      'USER',        'ACTIVE'),
    ('dave',  'dave@teamalarm.local',  '$2a$10$N9qo8uLOickgx2ZMRZoMyeapvT9gqHHhU1pKuMj2cpskE48fM3Kwy', 'Phạm Đức Duy',   'USER',        'ACTIVE')
ON CONFLICT (username) DO NOTHING;

-- 2. Tạo nhóm mẫu & gán đủ 4 vai trò (OWNER, ADMIN, EDITOR, VIEWER) nếu chưa có nhóm nào
DO $$
DECLARE
    v_alice_id BIGINT;
    v_bob_id   BIGINT;
    v_carol_id BIGINT;
    v_dave_id  BIGINT;
    v_group_id BIGINT;
    v_ev_grp   BIGINT;
    v_ev_per   BIGINT;
BEGIN
    IF NOT EXISTS (SELECT 1 FROM groups) THEN
        SELECT id INTO v_alice_id FROM users WHERE username = 'alice';
        SELECT id INTO v_bob_id   FROM users WHERE username = 'bob';
        SELECT id INTO v_carol_id FROM users WHERE username = 'carol';
        SELECT id INTO v_dave_id  FROM users WHERE username = 'dave';

        INSERT INTO groups (name, description, created_by)
        VALUES (
            'Nhóm Đồ Án Lập Trình Mạng',
            'Phát triển Hệ thống Đặt Lịch & Nhắc Nhở Thời Gian Thực TeamAlarm',
            v_alice_id
        )
        RETURNING id INTO v_group_id;

        INSERT INTO group_members (group_id, user_id, role_code) VALUES
            (v_group_id, v_alice_id, 'OWNER'),
            (v_group_id, v_bob_id,   'ADMIN'),
            (v_group_id, v_carol_id, 'EDITOR'),
            (v_group_id, v_dave_id,  'VIEWER');

        -- Lịch nhóm mẫu (gắn sẵn meeting_url 1-click để demo Vào họp ngay)
        INSERT INTO events (group_id, created_by, title, description, location, meeting_url, color, start_time, end_time)
        VALUES (
            v_group_id,
            v_alice_id,
            'Họp thống nhất giao thức WebSocket & Phân quyền 3NF',
            'Chốt cấu trúc gói tin JSON đồng bộ lịch theo version và luồng đẩy nhắc nhở realtime',
            'Google Meet',
            'https://meet.google.com/ta-demo-2026',
            '#2563EB',
            NOW() + INTERVAL '30 minutes',
            NOW() + INTERVAL '90 minutes'
        )
        RETURNING id INTO v_ev_grp;

        -- Các sự kiện mẫu phân bố trong tuần giúp trang Hôm nay & Lịch tuần sinh động khi demo
        DECLARE
            v_ev_standup BIGINT;
            v_ev_review  BIGINT;
            v_ev_rehearse BIGINT;
        BEGIN
            INSERT INTO events (group_id, created_by, title, description, location, meeting_url, color, start_time, end_time)
            VALUES (
                v_group_id,
                v_bob_id,
                'Standup đồng bộ tiến độ đầu ngày',
                'Điểm danh nhanh các đầu việc Backend, Frontend 3D và bộ test tích hợp.',
                'Google Meet',
                'https://meet.google.com/ta-standup-2026',
                '#06B6D4',
                NOW() + INTERVAL '4 hours',
                NOW() + INTERVAL '4 hours 30 minutes'
            )
            RETURNING id INTO v_ev_standup;

            INSERT INTO events (group_id, created_by, title, description, location, meeting_url, color, start_time, end_time)
            VALUES (
                v_group_id,
                v_carol_id,
                'Review giao diện Spatial 3D & Test báo thức',
                'Kiểm duyệt Chrono Orbit 3D, Focus Zen 3D và trải nghiệm mobile Sáng/Tối.',
                'Google Meet',
                'https://meet.google.com/ta-demo-2026',
                '#7C3AED',
                NOW() + INTERVAL '1 day 2 hours',
                NOW() + INTERVAL '1 day 3 hours 30 minutes'
            )
            RETURNING id INTO v_ev_review;

            INSERT INTO events (group_id, created_by, title, description, location, color, start_time, end_time)
            VALUES (
                v_group_id,
                v_alice_id,
                'Tổng duyệt thuyết trình bảo vệ đồ án',
                'Chạy thử toàn bộ kịch bản demo 1-cổng Docker, Alarm 3D và Meeting Poll.',
                'Phòng Lab B204',
                '#F59E0B',
                NOW() + INTERVAL '2 days 4 hours',
                NOW() + INTERVAL '2 days 5 hours 30 minutes'
            )
            RETURNING id INTO v_ev_rehearse;

            INSERT INTO event_participants (event_id, user_id, rsvp_status, responded_at) VALUES
                (v_ev_standup,  v_alice_id, 'ACCEPTED', NOW()),
                (v_ev_standup,  v_bob_id,   'ACCEPTED', NOW()),
                (v_ev_standup,  v_carol_id, 'ACCEPTED', NOW()),
                (v_ev_standup,  v_dave_id,  'TENTATIVE', NOW()),
                (v_ev_review,   v_alice_id, 'ACCEPTED', NOW()),
                (v_ev_review,   v_bob_id,   'ACCEPTED', NOW()),
                (v_ev_review,   v_carol_id, 'ACCEPTED', NOW()),
                (v_ev_review,   v_dave_id,  'PENDING',  NULL),
                (v_ev_rehearse, v_alice_id, 'ACCEPTED', NOW()),
                (v_ev_rehearse, v_bob_id,   'ACCEPTED', NOW()),
                (v_ev_rehearse, v_carol_id, 'PENDING',  NULL),
                (v_ev_rehearse, v_dave_id,  'PENDING',  NULL);
        END;

        -- Lịch cá nhân mẫu (group_id = NULL)
        INSERT INTO events (group_id, created_by, title, description, location, color, start_time, end_time)
        VALUES (
            NULL,
            v_alice_id,
            'Ôn tập bảo vệ thiết kế CSDL 3NF PostgreSQL',
            'Lịch trình cá nhân của Alice',
            'Tại nhà',
            '#10B981',
            NOW() + INTERVAL '2 hours',
            NOW() + INTERVAL '3 hours'
        )
        RETURNING id INTO v_ev_per;

        -- Người tham gia (RSVP)
        INSERT INTO event_participants (event_id, user_id, rsvp_status, responded_at) VALUES
            (v_ev_grp, v_alice_id, 'ACCEPTED', NOW()),
            (v_ev_grp, v_bob_id,   'ACCEPTED', NOW()),
            (v_ev_grp, v_carol_id, 'PENDING',  NULL),
            (v_ev_grp, v_dave_id,  'PENDING',  NULL),
            (v_ev_per, v_alice_id, 'ACCEPTED', NOW());

        -- Mốc nhắc nhở (hỗ trợ cả BOTH = WebSocket + Email và WEBSOCKET)
        INSERT INTO event_reminders (event_id, remind_before_minutes, remind_at, channel, status) VALUES
            (v_ev_grp, 15, NOW() + INTERVAL '15 minutes', 'BOTH',      'PENDING'),
            (v_ev_grp,  5, NOW() + INTERVAL '25 minutes', 'WEBSOCKET', 'PENDING'),
            (v_ev_per, 10, NOW() + INTERVAL '110 minutes', 'WEBSOCKET', 'PENDING');

        -- Thông báo hệ thống chào mừng mẫu
        INSERT INTO notifications (user_id, event_id, type, title, message, is_delivered, is_read) VALUES
            (v_alice_id, v_ev_grp, 'SYSTEM', 'Khởi tạo TeamAlarm thành công', 'Hệ thống đặt lịch & nhắc nhở nhóm chuẩn 3NF đã sẵn sàng.', FALSE, FALSE);

        -- Cuộc bình chọn giờ họp mẫu (Alice chưa vote -> hiện badge 1 trên Sidebar)
        INSERT INTO meeting_polls (group_id, created_by, title, description, location, meeting_url, color, duration_minutes, deadline_at, status)
        VALUES (
            v_group_id,
            v_alice_id,
            'Bình chọn giờ tổng duyệt bảo vệ Đồ án Mạng',
            'Cả nhóm chọn khung giờ thuận tiện để chạy thử demo WebSocket, Team Alarm & Meeting Poll trước ngày bảo vệ.',
            'Phòng Lab B204 / Google Meet',
            'https://meet.google.com/ta-demo-2026',
            '#2563EB',
            90,
            NOW() + INTERVAL '2 days',
            'OPEN'
        );
    END IF;

    IF NOT EXISTS (SELECT 1 FROM meeting_poll_options) AND EXISTS (SELECT 1 FROM meeting_polls) THEN
        SELECT id INTO v_bob_id   FROM users WHERE username = 'bob';
        SELECT id INTO v_carol_id FROM users WHERE username = 'carol';
        SELECT id INTO v_dave_id  FROM users WHERE username = 'dave';

        WITH target_poll AS (
            SELECT id FROM meeting_polls ORDER BY id ASC LIMIT 1
        ),
        opt1 AS (
            INSERT INTO meeting_poll_options (poll_id, start_time, end_time)
            SELECT id,
                   date_trunc('hour', NOW() + INTERVAL '1 day') + INTERVAL '30 minutes',
                   date_trunc('hour', NOW() + INTERVAL '1 day') + INTERVAL '120 minutes'
            FROM target_poll
            RETURNING id
        ),
        opt2 AS (
            INSERT INTO meeting_poll_options (poll_id, start_time, end_time)
            SELECT id,
                   date_trunc('hour', NOW() + INTERVAL '2 days') + INTERVAL '1 hour',
                   date_trunc('hour', NOW() + INTERVAL '2 days') + INTERVAL '150 minutes'
            FROM target_poll
            RETURNING id
        ),
        opt3 AS (
            INSERT INTO meeting_poll_options (poll_id, start_time, end_time)
            SELECT id,
                   date_trunc('hour', NOW() + INTERVAL '3 days') + INTERVAL '2 hours',
                   date_trunc('hour', NOW() + INTERVAL '3 days') + INTERVAL '210 minutes'
            FROM target_poll
            RETURNING id
        )
        INSERT INTO meeting_poll_votes (option_id, user_id, vote_value)
        SELECT opt1.id, v_bob_id,   'YES'       FROM opt1
        UNION ALL SELECT opt1.id, v_carol_id, 'IF_NEEDED' FROM opt1
        UNION ALL SELECT opt1.id, v_dave_id,  'NO'        FROM opt1
        UNION ALL SELECT opt2.id, v_bob_id,   'YES'       FROM opt2
        UNION ALL SELECT opt2.id, v_carol_id, 'YES'       FROM opt2
        UNION ALL SELECT opt2.id, v_dave_id,  'YES'       FROM opt2
        UNION ALL SELECT opt3.id, v_bob_id,   'IF_NEEDED' FROM opt3
        UNION ALL SELECT opt3.id, v_carol_id, 'NO'        FROM opt3
        UNION ALL SELECT opt3.id, v_dave_id,  'YES'       FROM opt3;
    END IF;

    -- 3. Dữ liệu mẫu Công việc (Tasks & Checklist & Time-block) nếu chưa có task nào
    IF NOT EXISTS (SELECT 1 FROM tasks) AND EXISTS (SELECT 1 FROM groups) THEN
        SELECT id INTO v_alice_id FROM users WHERE username = 'alice';
        SELECT id INTO v_bob_id   FROM users WHERE username = 'bob';
        SELECT id INTO v_carol_id FROM users WHERE username = 'carol';
        SELECT id INTO v_dave_id  FROM users WHERE username = 'dave';
        SELECT id INTO v_group_id FROM groups ORDER BY id ASC LIMIT 1;
        SELECT id INTO v_ev_grp   FROM events WHERE group_id = v_group_id ORDER BY id ASC LIMIT 1;

        DECLARE
            v_task_personal BIGINT;
            v_task_bob_tb   BIGINT;
            v_task_action1  BIGINT;
            v_ev_tb_bob     BIGINT;
        BEGIN
            -- Task cá nhân của Alice
            INSERT INTO tasks (group_id, created_by, assignee_id, title, description, priority, status, due_at)
            VALUES (
                NULL, v_alice_id, v_alice_id,
                'Soạn slide tóm tắt kiến trúc 3NF & WebSocket',
                'Chuẩn bị sơ đồ ERD 19 bảng và luồng báo thức deadline để trình bày.',
                'HIGH', 'IN_PROGRESS', NOW() + INTERVAL '5 hours'
            )
            RETURNING id INTO v_task_personal;

            INSERT INTO task_checklist_items (task_id, title, is_completed, sort_order, completed_by, completed_at) VALUES
                (v_task_personal, 'Vẽ sơ đồ 5 bảng Tasks & Task Alarms', TRUE,  0, v_alice_id, NOW()),
                (v_task_personal, 'Chụp ảnh màn hình Kanban & AlarmModal', FALSE, 1, NULL, NULL),
                (v_task_personal, 'Kiểm tra lại demo tài khoản dave', FALSE, 2, NULL, NULL);

            INSERT INTO task_reminders (task_id, remind_before_minutes, remind_at, channel, status)
            VALUES (v_task_personal, 30, NOW() + INTERVAL '270 minutes', 'WEBSOCKET', 'PENDING');

            -- 2 Action Items gắn vào cuộc họp nhóm
            INSERT INTO tasks (group_id, event_id, created_by, assignee_id, title, description, priority, status, due_at)
            VALUES (
                v_group_id, v_ev_grp, v_alice_id, v_carol_id,
                'Hoàn thiện tài liệu API WebSocket TASK_*',
                'Ghi rõ gói tin request/push và quy tắc phân quyền VIEWER assignee.',
                'MEDIUM', 'TODO', NOW() + INTERVAL '1 day'
            )
            RETURNING id INTO v_task_action1;

            INSERT INTO task_checklist_items (task_id, title, is_completed, sort_order) VALUES
                (v_task_action1, 'Liệt kê 15 action TASK_*', FALSE, 0),
                (v_task_action1, 'Ghi chú payload TASK_ALARM_TRIGGERED', FALSE, 1);

            INSERT INTO task_reminders (task_id, remind_before_minutes, remind_at, channel, status)
            VALUES (v_task_action1, 60, NOW() + INTERVAL '23 hours', 'WEBSOCKET', 'PENDING');

            INSERT INTO tasks (group_id, event_id, created_by, assignee_id, title, description, priority, status, due_at)
            VALUES (
                v_group_id, v_ev_grp, v_alice_id, v_bob_id,
                'Cấu hình kiểm thử tích hợp ReminderScheduler cho Task',
                'Chạy test nhắc trước hạn, quá hạn 1 lần và cooldown Ping 60 giây.',
                'HIGH', 'IN_PROGRESS', NOW() + INTERVAL '6 hours'
            )
            RETURNING id INTO v_task_bob_tb;

            -- Time-block mẫu của Bob gắn vào task của Bob
            INSERT INTO events (group_id, created_by, title, description, location, color, start_time, end_time)
            VALUES (
                v_group_id, v_bob_id,
                '[Task] Cấu hình kiểm thử tích hợp ReminderScheduler cho Task',
                'Khung giờ tập trung xử lý integration test.',
                'Lab B204',
                '#F59E0B',
                NOW() + INTERVAL '3 hours',
                NOW() + INTERVAL '4 hours 30 minutes'
            )
            RETURNING id INTO v_ev_tb_bob;

            INSERT INTO event_participants (event_id, user_id, rsvp_status, responded_at) VALUES
                (v_ev_tb_bob, v_bob_id, 'ACCEPTED', NOW());

            UPDATE tasks SET scheduled_event_id = v_ev_tb_bob WHERE id = v_task_bob_tb;

            INSERT INTO task_reminders (task_id, remind_before_minutes, remind_at, channel, status)
            VALUES (v_task_bob_tb, 30, NOW() + INTERVAL '330 minutes', 'WEBSOCKET', 'PENDING');

            -- Task nhóm CHƯA PHÂN CÔNG (để demo nút "Nhận việc")
            INSERT INTO tasks (group_id, created_by, assignee_id, title, description, priority, status, due_at)
            VALUES (
                v_group_id, v_alice_id, NULL,
                'Chuẩn bị kịch bản Q&A bảo vệ đồ án',
                'Chưa có người nhận — thành viên EDITOR/ADMIN/OWNER bấm Nhận việc để phụ trách.',
                'MEDIUM', 'TODO', NOW() + INTERVAL '2 days'
            );

            -- Task nhóm QUÁ HẠN của Dave (để demo badge đỏ & nút Ping thúc ngay)
            INSERT INTO tasks (group_id, created_by, assignee_id, title, description, priority, status, due_at, overdue_notified_at)
            VALUES (
                v_group_id, v_alice_id, v_dave_id,
                'Kiểm tra giao diện mobile cho trang Công việc',
                'Rà soát hiển thị Kanban và AlarmModal trên màn hình điện thoại.',
                'URGENT', 'TODO', NOW() - INTERVAL '2 hours', NOW() - INTERVAL '1 hour'
            );
        END;
    END IF;
END $$;
