-- 외부 에이전트 OAuth 인가 서버(APP-885). 표 셋을 더할 뿐 기존 행은 건드리지 않는다.
--
-- 앞의 둘은 Spring Authorization Server 의 JDBC 저장소(`JdbcRegisteredClientRepository`·
-- `JdbcOAuth2AuthorizationService`)가 이름과 열을 고정해 읽고 쓰는 표다. 그래서 우리 복수형 표 이름
-- 관례의 예외이고, 열 구성은 SAS 7.1.1 이 주는 스키마를 그대로 따른다. SAS 스키마 머리의 안내대로
-- PostgreSQL 에서는 `blob` 을 `text` 로, `timestamp` 를 `timestamptz` 로 바꿨다.
--
-- 되돌리려면 뒤 마이그레이션에서 세 표를 지운다. 운영은 OAuth 가 꺼진 채 배포되므로 그때까지 행이 생기지 않는다.

CREATE TABLE oauth2_registered_client (
    id                            varchar(100)  NOT NULL,
    client_id                     varchar(100)  NOT NULL,
    client_id_issued_at           timestamptz   DEFAULT CURRENT_TIMESTAMP NOT NULL,
    client_secret                 varchar(200)  DEFAULT NULL,
    client_secret_expires_at      timestamptz   DEFAULT NULL,
    client_name                   varchar(200)  NOT NULL,
    client_authentication_methods varchar(1000) NOT NULL,
    authorization_grant_types     varchar(1000) NOT NULL,
    redirect_uris                 varchar(1000) DEFAULT NULL,
    post_logout_redirect_uris     varchar(1000) DEFAULT NULL,
    scopes                        varchar(1000) NOT NULL,
    client_settings               varchar(2000) NOT NULL,
    token_settings                varchar(2000) NOT NULL,
    PRIMARY KEY (id)
);

-- 자체 등록 클라이언트는 `client_id` 로 찾는다. SAS 스키마에는 없는 인덱스다
CREATE UNIQUE INDEX uk_oauth2_registered_client_client_id ON oauth2_registered_client (client_id);

CREATE TABLE oauth2_authorization (
    id                            varchar(100)  NOT NULL,
    registered_client_id          varchar(100)  NOT NULL,
    principal_name                varchar(200)  NOT NULL,
    authorization_grant_type      varchar(100)  NOT NULL,
    authorized_scopes             varchar(1000) DEFAULT NULL,
    attributes                    text          DEFAULT NULL,
    state                         varchar(500)  DEFAULT NULL,
    authorization_code_value      text          DEFAULT NULL,
    authorization_code_issued_at  timestamptz   DEFAULT NULL,
    authorization_code_expires_at timestamptz   DEFAULT NULL,
    authorization_code_metadata   text          DEFAULT NULL,
    access_token_value            text          DEFAULT NULL,
    access_token_issued_at        timestamptz   DEFAULT NULL,
    access_token_expires_at       timestamptz   DEFAULT NULL,
    access_token_metadata         text          DEFAULT NULL,
    access_token_type             varchar(100)  DEFAULT NULL,
    access_token_scopes           varchar(1000) DEFAULT NULL,
    oidc_id_token_value           text          DEFAULT NULL,
    oidc_id_token_issued_at       timestamptz   DEFAULT NULL,
    oidc_id_token_expires_at      timestamptz   DEFAULT NULL,
    oidc_id_token_metadata        text          DEFAULT NULL,
    refresh_token_value           text          DEFAULT NULL,
    refresh_token_issued_at       timestamptz   DEFAULT NULL,
    refresh_token_expires_at      timestamptz   DEFAULT NULL,
    refresh_token_metadata        text          DEFAULT NULL,
    user_code_value               text          DEFAULT NULL,
    user_code_issued_at           timestamptz   DEFAULT NULL,
    user_code_expires_at          timestamptz   DEFAULT NULL,
    user_code_metadata            text          DEFAULT NULL,
    device_code_value             text          DEFAULT NULL,
    device_code_issued_at         timestamptz   DEFAULT NULL,
    device_code_expires_at        timestamptz   DEFAULT NULL,
    device_code_metadata          text          DEFAULT NULL,
    PRIMARY KEY (id)
);

-- 진행 중인 인가 요청은 state 로 찾고, 쓰지 않은 등록 정리는 클라이언트별 인가 기록 유무를 본다
CREATE INDEX idx_oauth2_authorization_state ON oauth2_authorization (state);
CREATE INDEX idx_oauth2_authorization_registered_client_id ON oauth2_authorization (registered_client_id);

-- 자체 등록 상한을 세는 시도 기록. 등록 성공 여부와 상관없이 상한을 통과한 요청마다 한 줄이다.
-- IP 는 `clientIpOf`(톰캣 RemoteIpValve 가 복원한 주소)이고 하루가 지나면 정리 스케줄러가 지운다
CREATE TABLE agent_oauth_registration_attempts
(
  id           VARCHAR(13)                 NOT NULL,
  ip           VARCHAR(45)                 NOT NULL,
  attempted_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_agent_oauth_registration_attempts PRIMARY KEY (id)
);

CREATE INDEX idx_agent_oauth_registration_attempts_ip_attempted_at
    ON agent_oauth_registration_attempts (ip, attempted_at);
CREATE INDEX idx_agent_oauth_registration_attempts_attempted_at
    ON agent_oauth_registration_attempts (attempted_at);
