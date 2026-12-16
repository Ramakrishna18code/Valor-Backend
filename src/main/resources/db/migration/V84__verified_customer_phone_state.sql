alter table users add column phone_verified boolean not null default false;
update users u set phone_verified=true where u.phone is not null and exists (select 1 from otp_verifications o where o.phone=u.phone and o.verified_at is not null);
