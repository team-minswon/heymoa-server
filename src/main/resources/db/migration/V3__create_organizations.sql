create table organizations
(
  id         bigserial primary key,
  public_id  varchar(32)              not null unique,
  name       varchar(255)             not null,
  created_at timestamp with time zone not null,
  updated_at timestamp with time zone not null
);

create table organization_members
(
  id              bigserial primary key,
  organization_id bigint                   not null references organizations (id) on delete cascade,
  user_id         bigint                   not null references users (id) on delete cascade,
  role            varchar(50)              not null,
  joined_at       timestamp with time zone not null,
  created_at      timestamp with time zone not null,
  updated_at      timestamp with time zone not null,
  unique (organization_id, user_id)
);

create table organization_entitlements
(
  id              bigserial primary key,
  organization_id bigint                   not null references organizations (id) on delete cascade,
  plan_code       varchar(50)              not null,
  created_at      timestamp with time zone not null,
  updated_at      timestamp with time zone not null,
  unique (organization_id)
);
