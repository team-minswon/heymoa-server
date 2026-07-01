create table users
(
  id             bigserial primary key,
  name           varchar(255)             not null,
  email          varchar(255)             not null unique,
  email_verified boolean                  not null,
  image          varchar(255),
  created_at     timestamp with time zone not null,
  updated_at     timestamp with time zone not null
);

create table accounts
(
  id          bigserial primary key,
  user_id     bigint                   not null references users (id) on delete cascade,
  account_id  varchar(255)             not null,
  provider_id varchar(255)             not null,
  created_at  timestamp with time zone not null,
  updated_at  timestamp with time zone not null,
  unique (provider_id, account_id)
);

create table sessions
(
  id         bigserial primary key,
  user_id    bigint                   not null references users (id) on delete cascade,
  token      varchar(128)             not null unique,
  expires_at timestamp with time zone not null,
  revoked_at timestamp with time zone,
  ip_address varchar(45),
  user_agent varchar(512),
  created_at timestamp with time zone not null,
  updated_at timestamp with time zone not null
);
