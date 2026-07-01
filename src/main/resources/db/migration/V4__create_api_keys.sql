create table api_keys
(
  id                 bigserial primary key,
  key_id             varchar(64)              not null unique,
  organization_id    bigint                   not null references organizations (id) on delete cascade,
  name               varchar(255)             not null,
  secret_key_hash    varchar(255)             not null unique,
  secret_suffix      varchar(4)               not null,
  revoked_at         timestamp with time zone null,
  last_used_at       timestamp with time zone null,
  created_by_user_id bigint                   not null references users (id),
  created_at         timestamp with time zone not null,
  updated_at         timestamp with time zone not null
);

create index idx_api_keys_organization_revoked_created
  on api_keys (organization_id, revoked_at, created_at desc);

create index idx_api_keys_created_by_user
  on api_keys (created_by_user_id);
