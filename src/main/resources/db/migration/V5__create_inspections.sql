create table analyses
(
  id              bigserial primary key,
  public_id       uuid                     not null unique,
  organization_id bigint                   not null references organizations (id) on delete cascade,
  api_key_id      bigint                   not null references api_keys (id),
  source          varchar(32)              not null,
  status          varchar(32)              not null,
  request_payload jsonb                    not null,
  created_at      timestamp with time zone not null,
  updated_at      timestamp with time zone not null
);

create index idx_analyses_organization_created
  on analyses (organization_id, created_at desc);

create index idx_analyses_api_key_created
  on analyses (api_key_id, created_at desc);

create index idx_analyses_status_created
  on analyses (status, created_at desc);

create table analysis_jobs
(
  id              bigserial primary key,
  analysis_id     bigint                   not null unique references analyses (id) on delete cascade,
  status          varchar(32)              not null,
  attempts        integer                  not null,
  available_at    timestamp with time zone not null,
  locked_at       timestamp with time zone,
  locked_by       varchar(128),
  last_error_code varchar(64),
  created_at      timestamp with time zone not null,
  updated_at      timestamp with time zone not null
);

create index idx_analysis_jobs_status_available
  on analysis_jobs (status, available_at);

create table usage_periods
(
  id              bigserial primary key,
  organization_id bigint                   not null references organizations (id) on delete cascade,
  period_start    timestamp with time zone not null,
  period_end      timestamp with time zone not null,
  limit_count     integer                  not null,
  used_count      integer                  not null,
  reserved_count  integer                  not null,
  created_at      timestamp with time zone not null,
  updated_at      timestamp with time zone not null,
  constraint uk_usage_periods_organization_period
    unique (organization_id, period_start, period_end)
);

create index idx_usage_periods_organization_period_start
  on usage_periods (organization_id, period_start);

create table analysis_usage_reservations
(
  id              bigserial primary key,
  analysis_id     bigint                   not null unique references analyses (id) on delete cascade,
  usage_period_id bigint                   not null references usage_periods (id),
  organization_id bigint                   not null references organizations (id) on delete cascade,
  units           integer                  not null,
  status          varchar(32)              not null,
  reserved_at     timestamp with time zone not null,
  committed_at    timestamp with time zone,
  released_at     timestamp with time zone,
  expires_at      timestamp with time zone not null,
  created_at      timestamp with time zone not null,
  updated_at      timestamp with time zone not null
);

create index idx_analysis_usage_usage_period_status
  on analysis_usage_reservations (usage_period_id, status);

create index idx_analysis_usage_status_expires
  on analysis_usage_reservations (status, expires_at);

create table webhook_endpoints
(
  id              bigserial primary key,
  public_id       uuid                     not null unique,
  organization_id bigint                   not null references organizations (id) on delete cascade,
  url             varchar(2048)            not null,
  secret          varchar(255),
  enabled         boolean                  not null,
  created_at      timestamp with time zone not null,
  updated_at      timestamp with time zone not null
);

create index idx_webhook_endpoints_organization
  on webhook_endpoints (organization_id);

create table webhook_deliveries
(
  id                 bigserial primary key,
  public_id          uuid                     not null unique,
  endpoint_id        bigint                   not null references webhook_endpoints (id) on delete cascade,
  analysis_id        bigint                   not null references analyses (id) on delete cascade,
  event_type         varchar(64)              not null,
  status             varchar(32)              not null,
  payload            jsonb                    not null,
  attempts           integer                  not null,
  next_attempt_at    timestamp with time zone not null,
  locked_at          timestamp with time zone,
  locked_by          varchar(128),
  last_status_code   integer,
  last_error_message varchar(1024),
  created_at         timestamp with time zone not null,
  updated_at         timestamp with time zone not null
);

create index idx_webhook_deliveries_status_next
  on webhook_deliveries (status, next_attempt_at);

create index idx_webhook_deliveries_analysis
  on webhook_deliveries (analysis_id);
