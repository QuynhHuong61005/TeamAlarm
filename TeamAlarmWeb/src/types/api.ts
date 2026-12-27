export type SystemRole = 'SUPER_ADMIN' | 'USER';
export type UserStatus = 'PENDING' | 'ACTIVE' | 'LOCKED';
export type GroupRoleCode = 'OWNER' | 'ADMIN' | 'EDITOR' | 'VIEWER';
export type InvitationStatus = 'PENDING' | 'ACCEPTED' | 'REJECTED' | 'CANCELLED';
export type EventStatus = 'SCHEDULED' | 'CANCELLED' | 'COMPLETED';
export type RsvpStatus = 'PENDING' | 'ACCEPTED' | 'DECLINED' | 'TENTATIVE';
export type ReminderChannel = 'WEBSOCKET' | 'EMAIL' | 'BOTH';
export type ReminderStatus = 'PENDING' | 'SENT' | 'CANCELLED';
export type NotificationType =
  | 'REMINDER'
  | 'ALARM_PING'
  | 'EVENT_CREATED'
  | 'EVENT_UPDATED'
  | 'EVENT_CANCELLED'
  | 'GROUP_INVITE'
  | 'ROLE_CHANGED'
  | 'POLL_CREATED'
  | 'POLL_CLOSED'
  | 'POLL_FINALIZED'
  | 'TASK_ASSIGNED'
  | 'TASK_UPDATED'
  | 'TASK_COMPLETED'
  | 'TASK_REMINDER'
  | 'TASK_OVERDUE'
  | 'TASK_PING'
  | 'TASK_UNASSIGNED'
  | 'SYSTEM';

export type TaskPriority = 'LOW' | 'MEDIUM' | 'HIGH' | 'URGENT';
export type TaskStatus = 'TODO' | 'IN_PROGRESS' | 'DONE' | 'CANCELLED';
export type TaskAlarmTriggerKind = 'REMINDER' | 'OVERDUE' | 'PING';

export type AlarmRecipientStateCode = 'PENDING' | 'SNOOZED' | 'ACKED' | 'SUPERSEDED';
export type AlarmFiringStatus = 'ACTIVE' | 'SUPERSEDED' | 'CANCELLED' | 'COMPLETED';
export type AlarmTriggerReason = 'SCHEDULED' | 'SNOOZE' | 'PING' | 'CATCH_UP';
export type PollStatus = 'OPEN' | 'CLOSED' | 'FINALIZED';
export type PollVoteValue = 'YES' | 'IF_NEEDED' | 'NO';

export type CalendarViewMode = 'day' | 'week' | 'month' | 'agenda';
export type WsConnectionStatus = 'CONNECTING' | 'CONNECTED' | 'RECONNECTING' | 'DISCONNECTED';

export type RecurrenceFrequency = 'DAILY' | 'WEEKLY' | 'MONTHLY' | 'YEARLY';
export type RecurrenceEditScope = 'THIS' | 'THIS_AND_FOLLOWING' | 'ALL';
export type BusyLevel = 'BUSY' | 'TENTATIVE';

export interface RecurrenceConfig {
  freq: 'NONE' | RecurrenceFrequency;
  interval: number;
  byDays: string[];
  endMode: 'NEVER' | 'COUNT' | 'UNTIL';
  count: number;
  untilDate: string;
}

export interface BusyBlock {
  startTime: string;
  endTime: string;
  busyLevel: BusyLevel;
  title: string;
  privateEvent: boolean;
  eventId?: number | null;
  groupName?: string | null;
}

export interface MemberConflictItem {
  userId: number;
  username: string;
  fullName: string;
  conflicts: BusyBlock[];
}

export interface ConflictCheckResponse {
  hasConflicts: boolean;
  hardConflictCount: number;
  tentativeConflictCount: number;
  memberConflicts: MemberConflictItem[];
}

export interface MemberFreeBusy {
  userId: number;
  username: string;
  fullName: string;
  roleCode?: string | null;
  avatarUrl?: string | null;
  blocks: BusyBlock[];
}

export interface SuggestedSlot {
  startTime: string;
  endTime: string;
  freeMemberCount: number;
  totalMemberCount: number;
  tentativeMemberCount: number;
  allFree: boolean;
}

export interface GroupFreeBusyResponse {
  groupId: number;
  from: string;
  to: string;
  durationMinutes: number;
  workDayStartHour: number;
  workDayEndHour: number;
  members: MemberFreeBusy[];
  suggestions: SuggestedSlot[];
}

export interface AppConfig {
  appEnv: string;
  mailEnabled: boolean;
  passwordResetEnabled?: boolean;
  avatarMaxSizeBytes?: number;
  aiEnabled?: boolean;
  version: string;
}

export interface User {
  id: number;
  username: string;
  email: string;
  fullName: string;
  avatarUrl?: string | null;
  systemRole: SystemRole;
  status: UserStatus;
  createdAt?: string;
  updatedAt?: string;
}

export interface GroupSummary {
  id: number;
  name: string;
  description?: string | null;
  createdBy: number;
  currentUserRole: GroupRoleCode;
  memberCount?: number;
  createdAt?: string;
  updatedAt?: string;
}

export interface GroupMember {
  groupId: number;
  userId: number;
  roleCode: GroupRoleCode;
  roleName?: string;
  username: string;
  email: string;
  fullName: string;
  avatarUrl?: string | null;
  joinedAt?: string;
  canManageGroup?: boolean;
  canManageMembers?: boolean;
  canCreateEvent?: boolean;
  canEditAnyEvent?: boolean;
}

export interface GroupInvitation {
  id: number;
  groupId: number;
  groupName?: string;
  inviterId: number;
  inviterUsername?: string;
  inviterFullName?: string;
  inviteeId: number;
  inviteeUsername?: string;
  inviteeFullName?: string;
  inviteeEmail?: string;
  intendedRole: GroupRoleCode;
  status: InvitationStatus;
  createdAt?: string;
  respondedAt?: string | null;
}

export interface EventReminderSlot {
  remindBeforeMinutes: number;
  channel: ReminderChannel;
}

export interface EventReminder {
  id?: number;
  eventId?: number;
  remindBeforeMinutes: number;
  remindAt?: string;
  channel: ReminderChannel;
  status?: ReminderStatus;
  sentAt?: string | null;
}

export interface EventParticipant {
  eventId?: number;
  userId: number;
  username: string;
  fullName: string;
  email?: string;
  avatarUrl?: string | null;
  rsvpStatus: RsvpStatus;
  respondedAt?: string | null;
}

export interface CalendarEvent {
  id: number;
  groupId?: number | null;
  groupName?: string | null;
  createdBy: number;
  creatorUsername?: string;
  creatorFullName?: string;
  title: string;
  description?: string | null;
  location?: string | null;
  meetingUrl?: string | null;
  color: string;
  startTime: string;
  endTime: string;
  status: EventStatus;
  version: number;
  recurrenceRule?: string | null;
  recurrenceUntil?: string | null;
  recurrenceTimezone?: string | null;
  parentEventId?: number | null;
  seriesMasterId?: number | null;
  recurrenceInstanceStart?: string | null;
  occurrenceKey?: string | null;
  recurring?: boolean;
  virtualOccurrence?: boolean;
  currentUserRsvp?: RsvpStatus | null;
  participants?: EventParticipant[];
  reminders?: EventReminder[];
  linkedTaskId?: number | null;
  linkedTaskTitle?: string | null;
  linkedTaskStatus?: TaskStatus | null;
  createdAt?: string;
  updatedAt?: string;
}

export interface NotificationItem {
  id: number;
  userId: number;
  eventId?: number | null;
  reminderId?: number | null;
  taskId?: number | null;
  type: NotificationType;
  title: string;
  message: string;
  delivered?: boolean;
  read?: boolean;
  createdAt: string;
}

export interface AlarmRecipientItem {
  firingId: number;
  userId: number;
  username: string;
  fullName: string;
  avatarUrl?: string | null;
  state: AlarmRecipientStateCode;
  snoozeUntil?: string | null;
  snoozeMinutes?: number | null;
  snoozeCount: number;
  ackedAt?: string | null;
  lastPingedAt?: string | null;
  lastPingedBy?: number | null;
  pingCount: number;
  updatedAt?: string;
  online: boolean;
}

export interface AlarmFiringSummary {
  id: number;
  eventId: number;
  reminderId?: number | null;
  occurrenceStart: string;
  occurrenceEnd: string;
  remindBeforeMinutes: number;
  status: AlarmFiringStatus;
  firedAt: string;
  eventTitle?: string;
  eventDescription?: string | null;
  eventLocation?: string | null;
  groupId?: number | null;
  groupName?: string | null;
  eventCreatedBy?: number | null;
}

export interface AlarmEventStatusResponse {
  firing: AlarmFiringSummary | null;
  teamRoster: AlarmRecipientItem[];
}

export interface ReminderTriggeredPayload {
  kind?: 'EVENT';
  firingId?: number;
  reminderId: number;
  eventId: number;
  remindBeforeMinutes: number;
  channel?: ReminderChannel;
  eventTitle: string;
  eventDescription?: string | null;
  eventLocation?: string | null;
  eventMeetingUrl?: string | null;
  eventStartTime: string;
  eventEndTime: string;
  occurrenceStart?: string;
  occurrenceEnd?: string;
  groupId?: number | null;
  groupName?: string | null;
  eventCreatedBy?: number | null;
  triggerReason?: AlarmTriggerReason;
  pingedByFullName?: string | null;
  teamRoster?: AlarmRecipientItem[] | null;
  isPreview?: boolean;
}

export interface TaskAlarmTriggeredPayload {
  kind: 'TASK';
  firingId: number;
  taskId: number;
  groupId?: number | null;
  groupName?: string | null;
  taskTitle: string;
  taskDescription?: string | null;
  priority: TaskPriority;
  dueAt?: string | null;
  remindBeforeMinutes: number;
  triggerKind: TaskAlarmTriggerKind;
  triggerReason: AlarmTriggerReason;
  pingedByFullName?: string | null;
  assigneeId?: number | null;
  assigneeFullName?: string | null;
}

export type ActiveAlarmPayload = ReminderTriggeredPayload | TaskAlarmTriggeredPayload;

export interface TaskChecklistItem {
  id: number;
  taskId: number;
  title: string;
  completed: boolean;
  sortOrder: number;
  completedBy?: number | null;
  completedAt?: string | null;
  createdAt?: string;
  updatedAt?: string;
}

export interface TaskReminderSlot {
  remindBeforeMinutes: number;
  channel: ReminderChannel;
}

export interface TaskReminder {
  id?: number;
  taskId?: number;
  remindBeforeMinutes: number;
  remindAt?: string;
  channel: ReminderChannel;
  status?: ReminderStatus;
  sentAt?: string | null;
}

export interface TaskLinkedEventSummary {
  id: number;
  title: string;
  startTime: string;
  endTime: string;
  groupId?: number | null;
  status: EventStatus;
  createdBy: number;
}

export interface TaskItem {
  id: number;
  groupId?: number | null;
  groupName?: string | null;
  eventId?: number | null;
  scheduledEventId?: number | null;
  createdBy: number;
  creatorUsername?: string;
  creatorFullName?: string;
  assigneeId?: number | null;
  assigneeUsername?: string | null;
  assigneeFullName?: string | null;
  assigneeAvatarUrl?: string | null;
  title: string;
  description?: string | null;
  priority: TaskPriority;
  status: TaskStatus;
  dueAt?: string | null;
  completedAt?: string | null;
  completedBy?: number | null;
  overdueNotifiedAt?: string | null;
  version: number;
  checklistTotal: number;
  checklistCompleted: number;
  overdue: boolean;
  hasPrivateTimeblock?: boolean;
  lastPingedAt?: string | null;
  activeAlarmFiringId?: number | null;
  linkedEvent?: TaskLinkedEventSummary | null;
  scheduledEvent?: TaskLinkedEventSummary | null;
  checklistItems?: TaskChecklistItem[];
  reminders?: TaskReminder[];
  createdAt?: string;
  updatedAt?: string;
}

export interface MeetingPollVote {
  optionId: number;
  userId: number;
  voteValue: PollVoteValue;
  votedAt?: string;
  username: string;
  fullName: string;
  avatarUrl?: string | null;
}

export interface MeetingPollOption {
  id: number;
  pollId: number;
  startTime: string;
  endTime: string;
  createdAt?: string;
  yesCount: number;
  ifNeededCount: number;
  noCount: number;
  votes: MeetingPollVote[];
}

export interface MeetingPoll {
  id: number;
  groupId: number;
  groupName?: string;
  createdBy: number;
  creatorUsername?: string;
  creatorFullName?: string;
  title: string;
  description?: string | null;
  location?: string | null;
  meetingUrl?: string | null;
  color: string;
  durationMinutes: number;
  deadlineAt?: string | null;
  status: PollStatus;
  finalizedOptionId?: number | null;
  finalizedEventId?: number | null;
  finalizedBy?: number | null;
  finalizedByFullName?: string | null;
  finalizedAt?: string | null;
  createdAt?: string;
  updatedAt?: string;
  totalMembers: number;
  voterCount: number;
  currentUserVoted: boolean;
  options: MeetingPollOption[];
}

export interface ApiErrorShape {
  code: string;
  message: string;
  details?: Record<string, unknown> | null;
}

export interface ToastMessage {
  id: string;
  text: string;
  variant: 'info' | 'success' | 'warning' | 'error';
}

export type AiParseMode = 'CREATE' | 'EDIT';

export interface AiEventDraft {
  groupId?: number | null;
  groupName?: string | null;
  title: string;
  description?: string | null;
  location?: string | null;
  meetingUrl?: string | null;
  color: string;
  startTime: string;
  endTime: string;
  reminders: EventReminderSlot[];
}

export interface AiConflictItem {
  eventId: number;
  title: string;
  startTime: string;
  endTime: string;
  groupId?: number | null;
  groupName?: string | null;
}

export interface AiParseEventRequest {
  prompt: string;
  mode: AiParseMode;
  timezone: string;
  eventId?: number | null;
  currentDraft?: Partial<AiEventDraft> | null;
}

export interface AiParseEventResponse {
  draft: AiEventDraft;
  warnings: string[];
  conflicts: AiConflictItem[];
}

export type AlarmSoundPreset = 'CHIME' | 'GENTLE' | 'CLASSIC' | 'URGENT' | 'DIGITAL';

export interface UserPreferences {
  userId?: number;
  alarmSound: AlarmSoundPreset;
  alarmVolume: number;
  alarmRepeat: boolean;
  dndEnabled: boolean;
  dndStartTime: string;
  dndEndTime: string;
  dndTimezone: string;
  dndAllowUrgentPing: boolean;
  notifyGroupInvite: boolean;
  notifyPoll: boolean;
  notifyTask: boolean;
  notifyEventAlarm: boolean;
  updatedAt?: string;
}

export interface GroupInviteLink {
  id: number;
  groupId: number;
  groupName?: string;
  groupDescription?: string | null;
  memberCount?: number;
  createdBy: number;
  creatorFullName?: string;
  code: string;
  intendedRole: GroupRoleCode;
  maxUses?: number | null;
  useCount: number;
  expiresAt?: string | null;
  revokedAt?: string | null;
  createdAt?: string;
}

export interface InviteLinkPreview {
  valid: boolean;
  reason?: string | null;
  code: string;
  groupId?: number | null;
  groupName?: string | null;
  groupDescription?: string | null;
  memberCount: number;
  intendedRole?: GroupRoleCode | null;
  expiresAt?: string | null;
  remainingUses?: number | null;
}

export interface CalendarFeedSettings {
  exists: boolean;
  enabled: boolean;
  includePersonal: boolean;
  includeGroups: boolean;
  feedPath?: string | null;
  rotatedAt?: string | null;
}

export interface IcsImportPreviewItem {
  uid?: string | null;
  title: string;
  description?: string | null;
  location?: string | null;
  startTime: string;
  endTime: string;
  recurrenceRule?: string | null;
  reminders: number[];
  duplicate: boolean;
  warnings: string[];
}

export interface IcsImportPreviewResult {
  targetGroupId?: number | null;
  items: IcsImportPreviewItem[];
  warnings: string[];
}

export interface IcsImportCommitResult {
  importedCount: number;
  skippedCount: number;
  createdEventIds: number[];
  errors: string[];
}

export interface AiBriefingEventRef {
  id: number;
  title: string;
  startTime: string;
  endTime: string;
  groupName?: string | null;
  conflict: boolean;
}

export interface AiBriefingTaskRef {
  id: number;
  title: string;
  priority: TaskPriority;
  dueAt?: string | null;
  overdue: boolean;
  groupName?: string | null;
}

export interface AiBriefingResponse {
  range: 'TODAY' | 'WEEK';
  source: 'GEMINI' | 'LOCAL_SMART';
  headline: string;
  summary: string;
  topPriorities: string[];
  warnings: string[];
  stats: {
    eventCount: number;
    totalMeetingMinutes: number;
    conflictCount: number;
    overdueTaskCount: number;
    dueTaskCount: number;
    upcomingEvents: AiBriefingEventRef[];
    upcomingTasks: AiBriefingTaskRef[];
  };
}

export interface AiActionItemDraft {
  title: string;
  description?: string | null;
  priority: TaskPriority;
  dueAt?: string | null;
  suggestedAssigneeId?: number | null;
  suggestedAssigneeName?: string | null;
}

export interface AiActionItemsResponse {
  eventId: number;
  groupId?: number | null;
  canCreateGroupTasks: boolean;
  items: AiActionItemDraft[];
  warnings: string[];
}
