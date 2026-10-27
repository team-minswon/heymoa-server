-- 최초 회의 시작 때만 언어를 기록합니다. 기존 회의는 NULL로 유지합니다.
-- 애플리케이션을 되돌릴 때도 이미 고정된 언어를 보존하도록 열을 남깁니다.
ALTER TABLE notes ADD COLUMN language VARCHAR(2) CHECK (language IN ('ko', 'en'));
