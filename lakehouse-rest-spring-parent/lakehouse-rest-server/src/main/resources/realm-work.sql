-- 专属业务库停流后执行。旧任务没有可信域修订，切换前必须排空。
create table lakehouse_realm_quota (
    store_id varchar(36) primary key,
    max_tasks integer not null check (max_tasks >= 0)
);
insert into lakehouse_realm_quota select store_id, 16 from lakehouse_member_guard;

create table lakehouse_realm_work (
    kind varchar(16) not null,
    task_id varchar(64) not null,
    realm_scope varchar(96) not null,
    primary key(kind, task_id)
);
create index ix_realm_work_scope on lakehouse_realm_work(realm_scope,kind);

create table lakehouse_realm_trace (
    trace_id varchar(36) primary key,
    instance_id varchar(36) not null,
    realm_id bigint not null,
    revision bigint not null,
    occurred_at bigint not null,
    actor varchar(255) not null,
    operation_name varchar(32) not null,
    http_status integer not null
);
create index ix_realm_trace_time on lakehouse_realm_trace(instance_id,realm_id,occurred_at);
