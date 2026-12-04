-- V386__ontology_entity_domain_dual_column_repair.sql
-- OW-010（2026-12-03）：实体归属字段 domain_id / domain 双列一致性治理。
--
-- 背景：E11（2026-11-28）起写侧已保证两列同写（insertEntity / updateEntityDomain），
-- 但该日期之前的历史行可能存在 domain_id 指向某域而 domain 仍为 'default' 的漂移。
-- 本脚本做一次性历史修复：
--   1) 有 domain_id 且能解析出域码 → domain 订正为域码；
--   2) domain_id 为空 → domain 归一到 'default'（与 DDL 默认一致）。
-- 幂等：重复执行不改变已一致的行。

UPDATE ecos_ontology.ecos_ontology_entity e
SET domain = d.code
FROM ecos_ontology.ecos_domain d
WHERE e.domain_id = d.id
  AND e.domain IS DISTINCT FROM d.code;

UPDATE ecos_ontology.ecos_ontology_entity
SET domain = 'default'
WHERE domain_id IS NULL
  AND domain IS DISTINCT FROM 'default';

COMMENT ON COLUMN ecos_ontology.ecos_ontology_entity.domain IS
    'V386(OW-010): 兼容列——权威归属为 domain_id；本列由写侧随 domain_id 同步维护（禁单独写）';
