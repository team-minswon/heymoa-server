create table analysis_idempotency_keys
(
  id                   bigserial primary key,
  organization_id      bigint                   not null references organizations (id) on delete cascade,
  api_key_id           bigint                   not null references api_keys (id),
  idempotency_key      varchar(255)             not null,
  request_hash         varchar(64)              not null,
  status               varchar(32)              not null,
  analysis_id          bigint references analyses (id) on delete cascade,
  response_status_code integer,
  response_payload     text,
  created_at           timestamp with time zone not null,
  updated_at           timestamp with time zone not null,
  constraint uk_analysis_idempotency_keys_org_api_key
    unique (organization_id, api_key_id, idempotency_key)
);

create index idx_analysis_idempotency_keys_lookup
  on analysis_idempotency_keys (organization_id, api_key_id, idempotency_key);
