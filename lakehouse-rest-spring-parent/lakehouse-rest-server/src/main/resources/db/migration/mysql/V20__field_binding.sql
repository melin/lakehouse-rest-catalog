-- 历史记录没有可信的发布时列身份，不能按升级时的同名列自动回填。
ALTER TABLE lakehouse_data_policy ADD COLUMN field_binding TEXT;
ALTER TABLE lakehouse_column_tag ADD COLUMN field_binding TEXT;
ALTER TABLE lakehouse_quality_rule_version ADD COLUMN field_binding TEXT;
ALTER TABLE lakehouse_lineage_run ADD COLUMN asset_ids LONGTEXT;
ALTER TABLE lakehouse_lineage_run ADD COLUMN column_identities LONGTEXT;
ALTER TABLE lakehouse_lineage_column_edge ADD COLUMN field_digest VARCHAR(64);
