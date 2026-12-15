-- listTurnFlags: newest first (docs/modules/admin.md section 1).
CREATE INDEX turn_flags_newest_first ON turn_flags (created_at DESC, id DESC);
