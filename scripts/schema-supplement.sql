
-- 与 V12、V13 对齐。回执只存扫描 ID，实体没有关联关系，Hibernate 不生成外键。
alter table lakehouse_scan_receipt
    add foreign key (scan_id) references lakehouse_sensitivity_scan(id) on delete cascade;
create index ix_scan_receipt_scan on lakehouse_scan_receipt(scan_id);
insert into lakehouse_oidc_settings (id, enabled, revision) values (1, true, 0);
