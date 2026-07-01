create table onboarding_profiles
(
  id                 bigserial primary key,
  user_id            bigint                   not null references users (id) on delete cascade,
  acquisition_source varchar(80)              not null,
  user_type          varchar(80)              not null,
  primary_use_case   varchar(80)              not null,
  completed_at       timestamp with time zone not null,
  created_at         timestamp with time zone not null,
  updated_at         timestamp with time zone not null,
  unique (user_id)
);
