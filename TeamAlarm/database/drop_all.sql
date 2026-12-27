-- ============================================================================
-- Xóa toàn bộ bảng, trigger và hàm (chỉ được gọi khi dùng --reset-db)
-- ============================================================================

DROP TRIGGER IF EXISTS trg_user_preferences_updated_at ON user_preferences;
DROP TRIGGER IF EXISTS trg_user_calendar_feeds_updated_at ON user_calendar_feeds;
DROP TRIGGER IF EXISTS trg_user_avatars_updated_at ON user_avatars;
DROP TRIGGER IF EXISTS trg_task_alarm_recipient_states_updated_at ON task_alarm_recipient_states;
DROP TRIGGER IF EXISTS trg_task_checklist_items_updated_at ON task_checklist_items;
DROP TRIGGER IF EXISTS trg_tasks_before_update ON tasks;
DROP TRIGGER IF EXISTS trg_meeting_polls_updated_at ON meeting_polls;
DROP TRIGGER IF EXISTS trg_alarm_recipient_states_updated_at ON alarm_recipient_states;
DROP TRIGGER IF EXISTS trg_events_before_update ON events;
DROP TRIGGER IF EXISTS trg_groups_updated_at ON groups;
DROP TRIGGER IF EXISTS trg_users_updated_at ON users;

DROP FUNCTION IF EXISTS fn_events_before_update();
DROP FUNCTION IF EXISTS fn_set_updated_at();

DROP TABLE IF EXISTS task_alarm_recipient_states CASCADE;
DROP TABLE IF EXISTS task_alarm_firings CASCADE;
DROP TABLE IF EXISTS task_reminders CASCADE;
DROP TABLE IF EXISTS task_checklist_items CASCADE;
DROP TABLE IF EXISTS tasks CASCADE;
DROP TABLE IF EXISTS meeting_poll_votes CASCADE;
DROP TABLE IF EXISTS meeting_poll_options CASCADE;
DROP TABLE IF EXISTS meeting_polls CASCADE;
DROP TABLE IF EXISTS alarm_recipient_states CASCADE;
DROP TABLE IF EXISTS alarm_firings CASCADE;
DROP TABLE IF EXISTS notifications CASCADE;
DROP TABLE IF EXISTS event_reminders CASCADE;
DROP TABLE IF EXISTS event_participants CASCADE;
DROP TABLE IF EXISTS events CASCADE;
DROP TABLE IF EXISTS group_invitations CASCADE;
DROP TABLE IF EXISTS group_members CASCADE;
DROP TABLE IF EXISTS groups CASCADE;
DROP TABLE IF EXISTS group_roles CASCADE;
DROP TABLE IF EXISTS user_preferences CASCADE;
DROP TABLE IF EXISTS user_calendar_feeds CASCADE;
DROP TABLE IF EXISTS group_invite_links CASCADE;
DROP TABLE IF EXISTS user_avatars CASCADE;
DROP TABLE IF EXISTS password_reset_otps CASCADE;
DROP TABLE IF EXISTS users CASCADE;
