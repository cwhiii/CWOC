"""Pydantic models for the CWOC backend.

Defines all request/response models used by the API routes:
Tag, Settings, Chit, MultiValueEntry, Contact, ImportRequest.
"""

from typing import Optional, List, Dict, Any
from pydantic import BaseModel


class ShareEntry(BaseModel):
    user_id: str
    role: str  # "manager" or "viewer"

class SharedTagEntry(BaseModel):
    tag: str
    shares: List[ShareEntry]

class Tag(BaseModel):
    id: Optional[str] = None  # UUID v4, assigned by backend at creation time
    name: str
    color: Optional[str] = None
    fontColor: Optional[str] = None
    favorite: Optional[bool] = False

class Settings(BaseModel):
    user_id: str
    time_format: Optional[str] = None
    sex: Optional[str] = None
    snooze_length: Optional[str] = None
    default_filters: Optional[Any] = None  # Object {tab: "filter text"} or legacy List[str]
    alarm_orientation: Optional[str] = None
    active_clocks: Optional[str] = None  # JSON array of active clock format values, e.g. '["24hour","12hour"]'
    saved_locations: Optional[str] = None  # JSON array of saved location objects, e.g. '[{"label":"Home","address":"4 Rolling Mill Way, Canton, MA 02021","is_default":true}]'
    tags: Optional[List[Tag]] = None
    custom_colors: Optional[List[Any]] = None
    visual_indicators: Optional[Dict[str, Any]] = None
    chit_options: Optional[Dict[str, bool]] = None
    calendar_snap: Optional[str] = "15"
    week_start_day: Optional[str] = "0"  # 0=Sunday, 1=Monday, etc.
    work_start_hour: Optional[str] = "8"
    work_end_hour: Optional[str] = "17"
    work_days: Optional[str] = "1,2,3,4,5"  # CSV of day numbers (0=Sun, 1=Mon, ...)
    enabled_periods: Optional[str] = "Itinerary,Day,Week,Work,SevenDay,Month,Year"
    custom_days_count: Optional[str] = "7"  # for X Days view
    all_view_start_hour: Optional[str] = "0"  # hour range for non-work views
    all_view_end_hour: Optional[str] = "24"
    day_scroll_to_hour: Optional[str] = "5"  # initial scroll position on calendar load
    username: Optional[str] = None  # Display name for audit log attribution
    audit_log_max_days: Optional[int] = 1096
    audit_log_max_mb: Optional[int] = 1
    log_max_days: Optional[int] = 30
    log_max_mb: Optional[int] = 5
    default_notifications: Optional[Dict[str, Any]] = None  # { start: [...], due: [...] }
    unit_system: Optional[str] = "imperial"  # "imperial" or "metric"
    habits_success_window: Optional[str] = "30"  # "7", "30", "90", or "all"
    overdue_border_color: Optional[str] = "#b22222"  # Border color for overdue chits
    blocked_border_color: Optional[str] = "#DAA520"  # Border color for blocked chits
    shared_tags: Optional[Any] = None  # JSON array: [{"tag": "TagName", "shares": [{"user_id": "uuid", "role": "manager"|"viewer"}]}]
    kiosk_users: Optional[Any] = None  # JSON array of usernames for kiosk view
    hide_declined: Optional[str] = "0"  # "0" = show declined (faded), "1" = hide declined
    default_show_habits_on_calendar: Optional[str] = "1"  # "1" = enabled, "0" = disabled
    map_default_lat: Optional[str] = None    # Default map center latitude, e.g. "39.8283"
    map_default_lon: Optional[str] = None    # Default map center longitude, e.g. "-98.5795"
    map_default_zoom: Optional[str] = None   # Default map zoom level (1–18), e.g. "4"
    map_auto_zoom: Optional[str] = "1"       # "1" = auto-zoom to markers, "0" = use custom center/zoom
    email_account: Optional[str] = None      # JSON string: {email, display_name, imap_host, imap_port, smtp_host, smtp_port, username, password_encrypted}
    email_accounts: Optional[str] = None     # JSON array of account objects: [{id, email, display_name, imap_host, imap_port, smtp_host, smtp_port, username, password_encrypted}]
    attachment_max_size_mb: Optional[str] = "10"  # Max attachment file size in MB
    attachment_max_storage_mb: Optional[str] = "500"  # Max total attachment storage per user in MB (0 = unlimited)
    default_share_contacts: Optional[str] = "1"  # "1" = new contacts default to shared vault, "0" = private
    checklist_autosave: Optional[str] = "1"      # "1" = auto-save checklist changes, "0" = require manual save
    autosave_desktop: Optional[str] = "0"        # "1" = auto-save chit edits on desktop, "0" = manual save
    autosave_mobile: Optional[str] = "0"         # "1" = auto-save chit edits on mobile, "0" = manual save
    view_order: Optional[str] = None             # JSON array of tab names in user's preferred order
    recent_tags: Optional[List[str]] = None      # Recently used tag paths (persisted across sessions)
    paginate_email: Optional[str] = "0"          # "1" = paginate email view (50 per page), "0" = show all
    email_esc_quick_exit: Optional[str] = "0"    # "1" = ESC in email viewer exits chit too, "0" = just closes viewer
    bundles_multi_placement: Optional[str] = "0" # "1" = emails can appear in multiple bundles, "0" = first match only
    bundles_enabled: Optional[str] = "1"         # "1" = show bundle tabs, "0" = hide
    bundles_show_count: Optional[str] = "both"   # "both", "unread", "total", "none"
    show_map_thumbnails: Optional[str] = "1"     # "1" = show map thumbnails on cards, "0" = hide
    session_lifetime: Optional[str] = "24"       # Session lifetime in hours: "1", "12", "24", "168" (1 week), "720" (1 month), "0" (never expire)
    omni_layout: Optional[str] = None            # JSON string: layout config for Omni View sections
    omni_locked_filters: Optional[str] = None    # JSON string: locked filter defaults for Omni View
    omni_hst_clock_mode: Optional[str] = "both"  # HST bar clock mode: "hst", "system", or "both"
    omni_email_count: Optional[str] = "3"        # Number of emails to show per page in Omni View
    omni_normalize_colors: Optional[str] = "0"   # "1" = normalize chit colors by type in Omni View
    smart_actions_config: Optional[str] = None   # JSON string: {disabled: {}, disabledCategories: [], maxResults: 3, customDetectors: []}
    custom_view_filters: Optional[str] = None    # JSON string: per-view custom filter/sort defaults {viewName: {statuses, tags, priorities, people, text, display, sort, project}}
    email_block_tracking_pixels: Optional[str] = "1"   # "1" = strip 1x1/1x2 tracking images, "0" = allow
    email_external_content: Optional[str] = "allow"    # "block", "allow", "known_senders"
    email_read_receipts: Optional[str] = "never"       # "never", "always", "ask", "contacts_only"
    email_undo_send_delay: Optional[str] = "5"         # Seconds before send fires (undo window)
    email_group_by: Optional[str] = "date"             # "date" (Today/Yesterday/Last Week/Older) or "none"
    default_timezone: Optional[str] = None               # User's default IANA timezone (e.g. "America/Denver")
    timezone_override: Optional[str] = None              # Manual current timezone override (IANA timezone or null)
    default_view: Optional[str] = "Calendar"             # Default dashboard view on fresh site entry (Calendar, Checklists, Tasks, Projects, Notes, Email, Indicators, Alarms, Omni, Last Viewed)
    badges_completed_window: Optional[str] = "3"         # Recently-completed badges window: number of days ("3", "7", "30", "365") or "all"
    sound_settings: Optional[Dict[str, Any]] = None      # Sound library defaults per category: {alarm|timer|notification|email: {sound, volume, ramp_seconds}} (see routes/sounds.py)

class LocationEntry(BaseModel):
    """A single location entry within a chit's locations array."""
    address: str                          # Required: the address string
    label: Optional[str] = None           # Optional human-readable label (e.g., "Home", "Office")
    lat: Optional[float] = None           # Geocoded latitude
    lon: Optional[float] = None           # Geocoded longitude
    is_primary: bool = False              # True if this is the primary location


class Chit(BaseModel):
    class Config:
        extra = "ignore"

    id: Optional[str] = None
    title: Optional[str] = None
    note: Optional[str] = None
    tags: Optional[List[str]] = None
    start_datetime: Optional[str] = None
    end_datetime: Optional[str] = None
    due_datetime: Optional[str] = None
    point_in_time: Optional[str] = None          # Reference timestamp — not a deadline, not an event
    completed_datetime: Optional[str] = None
    status: Optional[str] = None
    priority: Optional[str] = None
    severity: Optional[str] = None  # Added severity here
    checklist: Optional[List[Dict[str, Any]]] = None
    alarm: Optional[bool] = None
    notification: Optional[bool] = None
    recurrence: Optional[str] = None
    recurrence_id: Optional[str] = None
    recurrence_rule: Optional[Dict[str, Any]] = None  # { freq, interval, byDay, until }
    recurrence_exceptions: Optional[List[Dict[str, Any]]] = None  # [{ date, completed, title, broken_off }]
    location: Optional[str] = None  # Denormalized primary location address (for backward compatibility)
    locations: Optional[List[LocationEntry]] = None  # Array of location entries with labels, coords, and primary flag
    location_shared_to_vault: Optional[bool] = True  # When true, location is shared to vault (visible to all users)
    color: Optional[str] = None
    people: Optional[List[str]] = None
    pinned: Optional[bool] = None
    archived: Optional[bool] = None
    deleted: Optional[bool] = None
    created_datetime: Optional[str] = None
    modified_datetime: Optional[str] = None
    is_project_master: Optional[bool] = False  # New field
    child_chits: Optional[List[str]] = None    # New field
    all_day: Optional[bool] = False            # All-day event flag
    timezone: Optional[str] = None             # IANA timezone (e.g., "America/Denver") or null for floating
    alerts: Optional[List[Dict[str, Any]]] = None  # Alarms, timers, stopwatches, notifications
    progress_percent: Optional[int] = None     # 0-100 progress percentage
    time_estimate: Optional[str] = None        # Free-text time estimate (e.g. "2h 30m")
    weather_data: Optional[str] = None         # JSON string of weather forecast data
    health_data: Optional[str] = None          # JSON string of health indicator readings
    habit: Optional[bool] = False                    # Explicit habit opt-in flag
    habit_goal: Optional[int] = 1                    # Completions per period target
    habit_success: Optional[int] = 0                 # Current period completion count
    show_on_calendar: Optional[bool] = True          # Whether habit appears on calendar
    habit_reset_period: Optional[str] = None         # Cooldown: null, "DAILY", "WEEKLY", "MONTHLY"
    habit_last_action_date: Optional[str] = None     # ISO date of last habit increment
    habit_hide_overall: Optional[bool] = False       # Hide overall % badge in view
    perpetual: Optional[bool] = False                # Starts now, continues forever
    shares: Optional[List[Any]] = None         # JSON array: [{"user_id": "uuid", "role": "manager"|"viewer"}]
    stealth: Optional[bool] = False            # When true, hides chit from all non-owner users
    assigned_to: Optional[str] = None          # UUID of the assigned user
    # Email fields (all optional — non-email chits have these as None)
    email_message_id: Optional[str] = None      # RFC 2822 Message-ID
    email_from: Optional[str] = None             # Sender address
    email_to: Optional[str] = None               # JSON array of recipient addresses
    email_cc: Optional[str] = None               # JSON array of CC addresses
    email_bcc: Optional[str] = None              # JSON array of BCC addresses
    email_subject: Optional[str] = None          # Subject line (also mapped to chit title)
    email_body_text: Optional[str] = None        # Plain-text body content
    email_date: Optional[str] = None             # ISO 8601 date from email Date header
    email_folder: Optional[str] = None           # "inbox", "sent", "drafts", "trash"
    email_status: Optional[str] = None           # "draft", "sent", "received"
    email_read: Optional[bool] = None            # Read/unread state
    email_in_reply_to: Optional[str] = None      # In-Reply-To Message-ID
    email_references: Optional[str] = None       # References header (space-separated Message-IDs)
    email_body_html: Optional[str] = None        # HTML body content for rich rendering
    email_account_id: Optional[str] = None       # ID of the email account this email belongs to
    attachments: Optional[str] = None            # JSON array of {id, filename, size, mime_type, uploaded_at}
    availability: Optional[str] = None           # "busy", "free", or null/"-" (unset)
    checklist_autosave: Optional[bool] = None     # Per-chit override: None=use global, True/False=override
    nest_thread_id: Optional[str] = None          # ID of an email chit in the target thread
    snoozed_until: Optional[str] = None           # ISO 8601 datetime — chit hidden from views until this time
    prerequisites: Optional[List[str]] = None      # JSON array of chit IDs that must be Complete before this chit is unblocked
    auto_complete_checklist: Optional[bool] = True   # When true, status auto-toggles based on checklist completion (default ON)
    email_send_at: Optional[str] = None              # ISO 8601 datetime — scheduled send time for Send Later
    email_request_read_receipt: Optional[bool] = False  # Request read receipt when sending

class MultiValueEntry(BaseModel):
    label: Optional[str] = None    # "Work", "Home", "Mobile", custom
    value: Optional[str] = None
    show_on_calendar: Optional[bool] = None  # For date entries: show as calendar event

class Contact(BaseModel):
    id: Optional[str] = None
    given_name: str                          # Required
    surname: Optional[str] = None
    middle_names: Optional[str] = None
    prefix: Optional[str] = None
    suffix: Optional[str] = None
    nickname: Optional[str] = None
    display_name: Optional[str] = None
    phones: Optional[List[MultiValueEntry]] = None
    emails: Optional[List[MultiValueEntry]] = None
    addresses: Optional[List[MultiValueEntry]] = None
    call_signs: Optional[List[MultiValueEntry]] = None
    x_handles: Optional[List[MultiValueEntry]] = None
    websites: Optional[List[MultiValueEntry]] = None
    dates: Optional[List[MultiValueEntry]] = None  # [{label: "Birthday", value: "1990-05-15"}, ...]
    has_signal: Optional[bool] = False
    signal_username: Optional[str] = None
    pgp_key: Optional[str] = None
    favorite: Optional[bool] = False
    color: Optional[str] = None
    organization: Optional[str] = None
    social_context: Optional[str] = None
    image_url: Optional[str] = None
    notes: Optional[str] = None
    tags: Optional[List[str]] = None
    shared_to_vault: Optional[bool] = False  # When true, contact is visible to all users
    created_datetime: Optional[str] = None
    modified_datetime: Optional[str] = None

class ImportRequest(BaseModel):
    mode: str   # "add" or "replace"
    data: dict  # The full ExportEnvelope


# ── Multi-User Models ────────────────────────────────────────────────

class UserCreate(BaseModel):
    username: str
    display_name: str
    password: str
    email: Optional[str] = None
    is_admin: Optional[bool] = False

class UserResponse(BaseModel):
    id: str
    username: str
    display_name: str
    email: Optional[str] = None
    is_admin: bool
    is_active: bool
    created_datetime: str

class LoginRequest(BaseModel):
    username: str
    password: str

class ProfileUpdate(BaseModel):
    display_name: Optional[str] = None
    email: Optional[str] = None
    phones: Optional[List[Dict[str, Any]]] = None
    emails_json: Optional[List[Dict[str, Any]]] = None
    addresses: Optional[List[Dict[str, Any]]] = None
    call_signs: Optional[List[Dict[str, Any]]] = None
    x_handles: Optional[List[Dict[str, Any]]] = None
    websites: Optional[List[Dict[str, Any]]] = None
    organization: Optional[str] = None
    social_context: Optional[str] = None
    notes: Optional[str] = None
    nickname: Optional[str] = None
    given_name: Optional[str] = None
    surname: Optional[str] = None
    middle_names: Optional[str] = None
    prefix: Optional[str] = None
    suffix: Optional[str] = None
    has_signal: Optional[bool] = None
    signal_username: Optional[str] = None
    pgp_key: Optional[str] = None
    color: Optional[str] = None
    tags: Optional[List[str]] = None

class PasswordChange(BaseModel):
    current_password: str
    new_password: str

class PrivatePgpKeyRequest(BaseModel):
    password: str
    private_pgp_key: Optional[str] = None


# ── ICS Import Models ────────────────────────────────────────────────────

class ICSImportRequest(BaseModel):
    ics_content: str
    target_user_id: Optional[str] = None

class ICSImportResponse(BaseModel):
    imported: int
    skipped: int
    errors: List[str] = []


# ── Notification Model ───────────────────────────────────────────────────

class Notification(BaseModel):
    id: Optional[str] = None
    user_id: str
    chit_id: str
    chit_title: Optional[str] = None
    owner_display_name: Optional[str] = None
    notification_type: str  # "invited" or "assigned"
    status: str = "pending"  # "pending", "accepted", "declined"
    created_datetime: Optional[str] = None


# ── Rules Engine Models ──────────────────────────────────────────────────

class RuleCreate(BaseModel):
    name: str
    description: Optional[str] = None
    enabled: Optional[bool] = True
    priority: Optional[int] = 0
    trigger_type: str
    conditions: Optional[dict] = None      # Condition_Tree JSON
    actions: Optional[list] = None         # Array of action objects
    confirm_before_apply: Optional[bool] = True
    schedule_config: Optional[dict] = None # For scheduled triggers
    habit_mode: Optional[bool] = False     # Track as habit (show in Habits view)
    habit_trigger_config: Optional[dict] = None  # For habit_achieved/missed/due triggers

class RuleUpdate(BaseModel):
    name: Optional[str] = None
    description: Optional[str] = None
    enabled: Optional[bool] = None
    priority: Optional[int] = None
    trigger_type: Optional[str] = None
    conditions: Optional[dict] = None
    actions: Optional[list] = None
    confirm_before_apply: Optional[bool] = None
    schedule_config: Optional[dict] = None
    habit_mode: Optional[bool] = None      # Track as habit (show in Habits view)
    habit_history: Optional[list] = None   # JSON array of habit execution entries (engine-managed)
    habit_trigger_config: Optional[dict] = None  # For habit_achieved/missed/due triggers

class RuleReorder(BaseModel):
    rule_ids: List[str]  # Ordered list of rule IDs


# ── Home Assistant Integration Models ────────────────────────────────────

class HAConfigUpdate(BaseModel):
    ha_base_url: Optional[str] = None
    ha_access_token: Optional[str] = None  # plaintext from frontend, encrypted before storage
    ha_poll_interval: Optional[int] = 30

class HAWebhookPayload(BaseModel):
    action: str                          # create_chit, add_checklist_item, update_chit, trigger_rule
    user_id: Optional[str] = None        # target user; defaults to configured_by admin
    chit_id: Optional[str] = None        # for update_chit, add_checklist_item
    chit_title: Optional[str] = None     # for lookup by title
    title: Optional[str] = None          # for create_chit
    note: Optional[str] = None
    tags: Optional[List[str]] = None
    status: Optional[str] = None
    priority: Optional[str] = None
    due_datetime: Optional[str] = None
    checklist: Optional[List[Dict[str, Any]]] = None
    item_text: Optional[str] = None      # for add_checklist_item
    fields: Optional[Dict[str, Any]] = None  # for update_chit (arbitrary field updates)
    payload: Optional[Dict[str, Any]] = None # for trigger_rule (passed as entity dict)


# ── Email Bundles Models ─────────────────────────────────────────────────

class BundleCreate(BaseModel):
    name: str
    description: Optional[str] = None
    color: Optional[str] = None

class BundleUpdate(BaseModel):
    name: Optional[str] = None
    description: Optional[str] = None
    color: Optional[str] = None
    omni_view: Optional[int] = None

class BundleReorder(BaseModel):
    bundle_ids: List[str]  # Ordered list of bundle IDs

class BundleRuleAssociate(BaseModel):
    rule_id: str


# ── Custom Objects Models ────────────────────────────────────────────────

class CustomZoneCreate(BaseModel):
    name: str

class CustomZoneUpdate(BaseModel):
    name: Optional[str] = None
    sort_order: Optional[int] = None

class BulkReorderRequest(BaseModel):
    object_ids: List[str]


class CustomObjectCreate(BaseModel):
    type: str
    sub_type: Optional[str] = None
    name: str
    value_type: str  # "integer", "decimal", "boolean", "string"
    units: Optional[str] = None
    metric_units: Optional[str] = None
    range_min: Optional[float] = None
    range_max: Optional[float] = None
    conditional_display: Optional[Dict[str, Any]] = None

class CustomObjectUpdate(BaseModel):
    name: Optional[str] = None
    sub_type: Optional[str] = None
    units: Optional[str] = None
    metric_units: Optional[str] = None
    range_min: Optional[float] = None
    range_max: Optional[float] = None
    active: Optional[bool] = None
    sort_order: Optional[int] = None
    conditional_display: Optional[Dict[str, Any]] = None

class ZoneAssignmentCreate(BaseModel):
    zone_id: str
    config: Optional[Dict[str, Any]] = None
    sort_order: Optional[int] = 0

class ZoneAssignmentUpdate(BaseModel):
    config: Optional[Dict[str, Any]] = None
    sort_order: Optional[int] = None
