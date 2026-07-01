create table webhook_attempts
(
  id                    bigserial primary key,
  webhook_delivery_id   bigint                   not null,
  attempt_number        integer                  not null,
  response_status       integer,
  error_type            varchar(64),
  response_body_excerpt varchar(1024),
  latency_ms            integer                  not null,
  created_at            timestamp with time zone not null,
  constraint fk_webhook_attempts_delivery
    foreign key (webhook_delivery_id)
      references webhook_deliveries (id)
      on delete cascade
);

create index idx_webhook_attempts_delivery
  on webhook_attempts (webhook_delivery_id);
