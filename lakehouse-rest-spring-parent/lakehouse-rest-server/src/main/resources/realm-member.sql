-- 仅用于已完成 V23 迁移、尚未接流量的专属业务库。注册库与既有独立单域库不执行。
alter table lakehouse_principal_role_grant add constraint fk_member_grant_user
    foreign key (principal_id) references lakehouse_principal(id);
alter table lakehouse_principal_role_grant add constraint fk_member_grant_role
    foreign key (principal_role_id) references lakehouse_principal_role(id);
alter table lakehouse_database add constraint fk_member_database_catalog
    foreign key (catalog_id) references lakehouse_catalog(id);
alter table lakehouse_table add constraint fk_member_table_database
    foreign key (database_id) references lakehouse_database(id);
alter table lakehouse_table add constraint fk_member_table_catalog
    foreign key (catalog_id) references lakehouse_catalog(id);
alter table lakehouse_permission_assignment add constraint fk_member_permission_catalog
    foreign key (catalog_id) references lakehouse_catalog(id);
create table lakehouse_member_guard (
    store_id varchar(36) primary key
);
insert into lakehouse_member_guard(store_id) select instance_id from lakehouse_realm where realm_id = 1;
