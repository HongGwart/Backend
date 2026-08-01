-- V3__add_audit_columns.sql — 감사 컬럼 정합
-- BaseEntity(@MappedSuperclass) 도입에 맞춰 네 테이블이 같은 감사 규칙을 따르게 한다.
-- node·facility는 V1에서 이미 두 컬럼을 갖고 있으므로 여기서는 edge·node_alias만 채운다.
--
-- ddl-auto=validate 이므로 이 마이그레이션 없이는 기동 자체가 실패한다.
-- 기존 행은 DEFAULT now()로 채워지며, 실제 생성 시각이 아니라 마이그레이션 시각이다
-- (그래프·별칭은 감사 시각을 읽는 코드가 없어 문제되지 않는다).

ALTER TABLE edge
  ADD COLUMN created_at TIMESTAMP NOT NULL DEFAULT now(),
  ADD COLUMN updated_at TIMESTAMP NOT NULL DEFAULT now();

ALTER TABLE node_alias
  ADD COLUMN created_at TIMESTAMP NOT NULL DEFAULT now(),
  ADD COLUMN updated_at TIMESTAMP NOT NULL DEFAULT now();
