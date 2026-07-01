create table idempotency_keys
(
  id                    bigserial primary key,
  organization_id       bigint                   not null references organizations (id) on delete cascade,
  api_key_id            bigint                   not null references api_keys (id),
  idempotency_key       varchar(255)             not null,
  request_fingerprint   varchar(64)              not null,
  status                varchar(32)              not null,
  response_status_code  integer,
  response_body         text,
  response_content_type varchar(255),
  locked_until          timestamp with time zone,
  completed_at          timestamp with time zone,
  expires_at            timestamp with time zone not null,
  created_at            timestamp with time zone not null,
  updated_at            timestamp with time zone not null,
  constraint uk_idempotency_keys_scoped_key
    unique (organization_id, api_key_id, idempotency_key)
);

create index idx_idempotency_keys_lookup
  on idempotency_keys (organization_id, api_key_id, idempotency_key);

create index idx_idempotency_keys_expires_at
  on idempotency_keys (expires_at);
