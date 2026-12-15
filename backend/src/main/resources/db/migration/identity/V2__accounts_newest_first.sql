-- listAdminAccounts: newest first (docs/modules/admin.md section 1).
CREATE INDEX accounts_newest_first ON accounts (created_at DESC, id DESC);
