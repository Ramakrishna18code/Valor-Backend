alter table refresh_tokens add column session_id varchar(36) null;
alter table refresh_tokens add column last_activity_at datetime(6) null;
create unique index uk_refresh_tokens_session_id on refresh_tokens(session_id);
