alter table refresh_tokens add column authenticated_at datetime(6) null;
alter table refresh_tokens add column session_expires_at datetime(6) null;
