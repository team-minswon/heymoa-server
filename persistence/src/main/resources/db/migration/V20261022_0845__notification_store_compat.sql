-- 알림 저장소 호환 단계(APP-1332, PRO-67-I05). 새 알림 종류를 담고 읽을 수 있게 열과 제약만 바꾼다. 기존 행의 값은 덮지 않는다.
--
-- 롤링 배포 중 옛 인스턴스와 공존한다: 두 열은 null 허용이라 옛 코드의 INSERT(열을 모름)가 그대로 성공하고, 유일 제약은
-- NULL 끼리 충돌하지 않아 옛 행·옛 인스턴스가 만든 행에 영향이 없다. 종류 CHECK 를 없애도 옛 코드는 초대만 만든다.
--
-- 롤백 하한: 새 종류(ANALYSIS_READY 등) 행이 한 건이라도 생긴 뒤에는 이 판보다 오래된 server 로 되돌리지 않는다. 옛 판은 종류를
-- enum 으로 읽어 알 수 없는 종류의 행을 불러오는 순간(단일 조회·읽음 처리) 변환에 실패한다. 되돌리기 전 확인:
--   SELECT count(*) FROM notifications WHERE type <> 'WORKSPACE_INVITATION';
--
-- 되돌리기: 새 종류 행이 없으면 아래를 거꾸로 하면 된다(열 DROP, 제약·인덱스 DROP, CHECK 재생성). 새 종류 행이 있으면 CHECK 는
-- 그 행을 먼저 지우거나 NOT VALID 로만 다시 걸 수 있다. 열은 지우지 않아도 옛 코드가 모른 채 둔다(레포 관례).
--
-- 잠금 대기에 상한을 건다(V20260929_2224 와 같은 판단) — 넘으면 마이그레이션 전체가 롤백되고 새 태스크 기동만 실패한다.
SET LOCAL lock_timeout = '5s';

ALTER TABLE notifications
    -- 목록을 그리는 표시용 값(알림이 만들어진 순간의 사본). 사람 이름·문장은 담지 않는다. 상한은 표시용 값 몇 개에 넉넉한 4KB
    ADD COLUMN payload    JSONB,
    -- 같은 사건의 알림이 두 번 생기지 않게 하는 키. 형식은 `<종류>:<원본 id>`
    ADD COLUMN dedupe_key VARCHAR(100),
    DROP CONSTRAINT ck_notifications_type,
    ADD CONSTRAINT ck_notifications_payload_size CHECK (payload IS NULL OR octet_length(payload::text) <= 4096),
    ADD CONSTRAINT uk_notifications_user_dedupe_key UNIQUE (user_id, dedupe_key);

-- 안 읽은 개수와 모두 읽음이 사용자의 안 읽은 행만 훑게 한다
CREATE INDEX idx_notifications_user_unread ON notifications (user_id) WHERE read_at IS NULL;
