-- 로컬의 빈 PostgreSQL에서만 실행합니다. 운영 스키마·데이터를 복사하지 않는 합성 표본입니다.
-- 저장소 루트에서 psql -f 로 실행하면 아래 상대 경로가 해석됩니다.
\set ON_ERROR_STOP on
CREATE TABLE transcript_segments (id bigint PRIMARY KEY, note_id varchar(13), started_at_ms bigint, sequence bigint);
INSERT INTO transcript_segments SELECT i, 'benchmark0001', (i/3)*1000, i FROM generate_series(1,200000) i;
CREATE INDEX idx_transcript_segments_note_started ON transcript_segments(note_id,started_at_ms);
CREATE UNIQUE INDEX uk_transcript_segments_note_sequence ON transcript_segments(note_id,sequence);
CREATE TABLE meeting_analysis_requests (id bigint PRIMARY KEY,note_id varchar(13),created_at timestamptz,callback_body text,rejected_at timestamptz,expired_at timestamptz);
INSERT INTO meeting_analysis_requests SELECT i,'benchmark0001',now()-i*interval '1 second',CASE WHEN i%10000=0 THEN NULL ELSE '{}' END,NULL,NULL FROM generate_series(1,200000) i;
CREATE INDEX idx_meeting_analysis_requests_note ON meeting_analysis_requests(note_id);
CREATE TABLE project_analysis_requests (id bigint PRIMARY KEY,project_id varchar(13),purpose varchar(32),created_at timestamptz,callback_body text,expired_at timestamptz);
INSERT INTO project_analysis_requests SELECT i,'benchmark0001',CASE WHEN i%2=0 THEN 'SUMMARY' ELSE 'RELATIONS' END,now()-i*interval '1 second',CASE WHEN i%10000=0 THEN NULL ELSE '{}' END,NULL FROM generate_series(1,200000) i;
CREATE INDEX idx_project_analysis_requests_project ON project_analysis_requests(project_id);
ANALYZE;
\echo BEFORE_TRANSCRIPT
EXPLAIN (ANALYZE,BUFFERS) SELECT id,started_at_ms,sequence FROM transcript_segments WHERE note_id='benchmark0001' AND (started_at_ms>63000000 OR (started_at_ms=63000000 AND sequence>189000)) ORDER BY started_at_ms,sequence LIMIT 301;
\echo BEFORE_MEETING_EXPIRY
EXPLAIN (ANALYZE,BUFFERS) SELECT id FROM meeting_analysis_requests WHERE callback_body IS NULL AND rejected_at IS NULL AND expired_at IS NULL AND created_at<now()-interval '12 minutes';
\echo BEFORE_PROJECT_EXPIRY
EXPLAIN (ANALYZE,BUFFERS) SELECT id FROM project_analysis_requests WHERE callback_body IS NULL AND expired_at IS NULL AND created_at<now()-interval '12 minutes';
\echo BEFORE_LATEST
EXPLAIN (ANALYZE,BUFFERS) SELECT * FROM meeting_analysis_requests WHERE note_id='benchmark0001' ORDER BY created_at DESC,id DESC LIMIT 1;
EXPLAIN (ANALYZE,BUFFERS) SELECT * FROM project_analysis_requests WHERE project_id='benchmark0001' AND purpose='SUMMARY' ORDER BY created_at DESC,id DESC LIMIT 1;

\i src/main/resources/db/migration/V20261005_1655__meeting_query_indexes.sql
ANALYZE;
\echo AFTER_TRANSCRIPT
EXPLAIN (ANALYZE,BUFFERS) SELECT id,started_at_ms,sequence FROM transcript_segments WHERE note_id='benchmark0001' AND (started_at_ms,sequence)>(63000000,189000) ORDER BY started_at_ms,sequence LIMIT 301;
\echo AFTER_MEETING_EXPIRY
EXPLAIN (ANALYZE,BUFFERS) SELECT id FROM meeting_analysis_requests WHERE callback_body IS NULL AND rejected_at IS NULL AND expired_at IS NULL AND created_at<now()-interval '12 minutes';
\echo AFTER_PROJECT_EXPIRY
EXPLAIN (ANALYZE,BUFFERS) SELECT id FROM project_analysis_requests WHERE callback_body IS NULL AND expired_at IS NULL AND created_at<now()-interval '12 minutes';
\echo AFTER_LATEST
EXPLAIN (ANALYZE,BUFFERS) SELECT * FROM meeting_analysis_requests WHERE note_id='benchmark0001' ORDER BY created_at DESC,id DESC LIMIT 1;
EXPLAIN (ANALYZE,BUFFERS) SELECT * FROM project_analysis_requests WHERE project_id='benchmark0001' AND purpose='SUMMARY' ORDER BY created_at DESC,id DESC LIMIT 1;
