-- APP-376: 이름·제목에 이미 저장된 제어문자를 공백으로 접는다.
--
-- 도메인(normalizeName/normalizeTitle)이 이제 저장 시점에 접지만, 그 전에 들어온 행은 그대로
-- 남는다. 줄바꿈이 든 이름이 초대 메일 평문 본문 같은 맥락에 실리면 가짜 안내 줄이 되므로
-- 기존 행도 같이 정리한다.
--
-- **되돌릴 수 없다.** 원래 어디에 줄바꿈이 있었는지를 남기지 않고 버린다 — 이름·제목에 든
-- 제어문자는 어느 화면에서도 의미가 없어 복원할 값이 아니라고 판단했다.
--
-- 설명(description)은 건드리지 않는다. 여러 줄이 정상 입력이고, 평문 맥락에 실리는 경로도 없다.
--
-- 문자 집합은 도메인 쪽 com.heymoa.common.domain.singleLine과 같다 — ASCII 제어문자에
-- NEL(U+0085)·LS(U+2028)·PS(U+2029)를 더한 것. E'' 문자열이라 \u 이스케이프가 해석된다.
-- 리터럴 문자를 그대로 적으면 소스에서 안 보여 나중에 편집하다 조용히 사라진다.
--
-- postgres:18.4(UTF8, 테스트가 쓰는 그 이미지)에서 직접 확인했다 — '제품팀 2025'는 안 걸리고
-- 'a<U+2028>b'와 'a<U+0085>b'는 걸린다. \u가 escape로 안 먹었다면 클래스에 문자 0·2·5·8·9와 u가
-- 그대로 들어가 이름 속 숫자가 공백이 됐을 것이다. 되돌릴 수 없는 UPDATE라 추정으로 두지 않았다.
--
-- 접은 결과가 빈 문자열이 되는 행(값 전체가 제어문자)은 NULLIF/COALESCE로 원값을 유지한다.
-- NOT NULL 컬럼에 빈 이름을 넣느니 사람이 보고 판단하는 편이 낫다. 그런 행은 이 마이그레이션
-- 뒤에도 남으므로 아래로 찾는다.
--   SELECT id, name FROM workspaces
--    WHERE btrim(regexp_replace(name, E'[[:cntrl:]\u0085\u2028\u2029]+', ' ', 'g')) = '';

UPDATE workspaces
SET name = COALESCE(NULLIF(btrim(regexp_replace(name, E'[[:cntrl:]\u0085\u2028\u2029]+', ' ', 'g')), ''), name)
WHERE name ~ E'[[:cntrl:]\u0085\u2028\u2029]';

UPDATE projects
SET name = COALESCE(NULLIF(btrim(regexp_replace(name, E'[[:cntrl:]\u0085\u2028\u2029]+', ' ', 'g')), ''), name)
WHERE name ~ E'[[:cntrl:]\u0085\u2028\u2029]';

UPDATE notes
SET title = COALESCE(NULLIF(btrim(regexp_replace(title, E'[[:cntrl:]\u0085\u2028\u2029]+', ' ', 'g')), ''), title)
WHERE title ~ E'[[:cntrl:]\u0085\u2028\u2029]';

UPDATE agent_chats
SET title = COALESCE(NULLIF(btrim(regexp_replace(title, E'[[:cntrl:]\u0085\u2028\u2029]+', ' ', 'g')), ''), title)
WHERE title ~ E'[[:cntrl:]\u0085\u2028\u2029]';
