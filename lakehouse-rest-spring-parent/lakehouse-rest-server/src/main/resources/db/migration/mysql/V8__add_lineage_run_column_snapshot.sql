-- 独立保存一次运行的列映射。旧记录保留 NULL，聚合表无法重建历史。
ALTER TABLE lakehouse_lineage_run ADD COLUMN column_snapshot_json longtext COMMENT '本次运行的列血缘快照';
