create table inspections (
    id bigserial primary key,
    public_id varchar(64) not null unique,
    organization_id bigint not null references organizations(id) on delete cascade,
    api_key_id bigint not null references api_keys(id),
    source varchar(32) not null,
    status varchar(32) not null,
    request_payload jsonb not null,
    created_at timestamp with time zone not null,
    updated_at timestamp with time zone not null
);

create index idx_inspections_organization_created
    on inspections (organization_id, created_at desc);

create index idx_inspections_api_key_created
    on inspections (api_key_id, created_at desc);

create index idx_inspections_status_created
    on inspections (status, created_at desc);
