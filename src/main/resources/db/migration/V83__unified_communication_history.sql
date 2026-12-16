alter table communication_messages add column recipient_type varchar(20);
alter table communication_messages add column business_category varchar(40);
alter table communication_messages add column direction varchar(20) not null default 'OUTBOUND';
alter table communication_messages add column locale varchar(20);
alter table communication_messages add column service_request_id bigint;
alter table communication_messages add column service_visit_id bigint;
alter table communication_messages add column invoice_id bigint;
alter table communication_messages add column payment_id bigint;
alter table communication_messages add column amc_contract_id bigint;
alter table communication_messages add column lift_id bigint;
alter table communication_messages add column building_id bigint;
alter table communication_messages add column sensitive_redacted boolean not null default false;

update communication_messages m set m.recipient_type=(select case when u.role='CUSTOMER' then 'CUSTOMER' when u.role='TECHNICIAN' then 'TECHNICIAN' else 'ADMIN' end from users u where u.id=m.recipient_user_id),
    m.business_category=case
      when upper(m.template_key) like '%PAYMENT%' or upper(m.template_key) like '%INVOICE%' then 'FINANCE_PAYMENTS'
      when upper(m.template_key) like '%AMC%' then 'AMC_RENEWALS'
      when upper(m.template_key) like '%ACCOUNT%' or upper(m.template_key) like '%OTP%' then 'ACCOUNT_SECURITY'
      when upper(m.template_key) like '%ADMIN%' then 'CUSTOMER_SUPPORT'
      else 'SERVICE_MAINTENANCE' end
where m.recipient_type is null;

create table communication_status_events (
  id bigint primary key auto_increment,
  communication_message_id bigint not null,
  previous_status varchar(20),
  new_status varchar(20) not null,
  provider varchar(80),
  provider_message_id varchar(160),
  attempt_number int not null default 0,
  safe_reason varchar(1000),
  occurred_at datetime not null default current_timestamp,
  constraint fk_comm_status_message foreign key (communication_message_id) references communication_messages(id) on delete restrict
);
create index idx_comm_status_message_time on communication_status_events(communication_message_id, occurred_at, id);

create table communication_consent_events (
  id bigint primary key auto_increment,
  user_id bigint not null,
  channel varchar(20) not null,
  purpose varchar(40) not null,
  previous_state boolean,
  new_state boolean not null,
  source varchar(40) not null,
  consent_version varchar(40),
  recorded_at datetime not null default current_timestamp,
  constraint fk_comm_consent_user foreign key (user_id) references users(id) on delete restrict
);
create index idx_comm_consent_user_time on communication_consent_events(user_id, recorded_at, id);
create index idx_comm_message_history on communication_messages(recipient_user_id, recipient_type, business_category, channel, created_at, id);
alter table communication_preferences add column promotional_whatsapp_enabled boolean not null default false;
alter table communication_preferences add column promotional_sms_enabled boolean not null default false;
alter table communication_preferences add column promotional_email_enabled boolean not null default false;
alter table communication_preferences add column finance_preferred_mobile_channel varchar(20);

