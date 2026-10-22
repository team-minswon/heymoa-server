-- 「검토할 결과가 준비되었습니다」 알림 생산 플래그(APP-1342, PRO-67-I22)를 운영 플래그 표에 쓸 수 있게 키 CHECK 를 넓힌다.
-- 행은 넣지 않는다 — 행이 없으면 설정(meeting-followup.flag-defaults.analysis-ready-produce, 기본 거짓)이고, 켜는 것은 사람이 SQL 로 한다.
-- 넓히기만 하므로 옛 인스턴스가 쓰는 키에 영향이 없다. 되돌리기: 이 키의 행을 지우고 앞의 CHECK 로 다시 건다.
SET LOCAL lock_timeout = '5s';

ALTER TABLE followup_operational_flags
    DROP CONSTRAINT ck_followup_operational_flags_key,
    ADD CONSTRAINT ck_followup_operational_flags_key
        CHECK (flag_key IN ('reminder_produce', 'reminder_consume', 'auto_end_execute', 'eligible_since',
                            'analysis_ready_produce'));
