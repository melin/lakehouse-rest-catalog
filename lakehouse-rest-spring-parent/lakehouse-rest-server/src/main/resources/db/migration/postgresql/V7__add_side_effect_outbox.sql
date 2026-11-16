-- V7：外部副作用 outbox（事件投递的「意图先落库」）
--
-- 与 MySQL 侧同一语义，仅方言不同：注释用 comment on 单独写，全文检索类型用 text。
-- 理由与取舍见 mysql/V7__add_side_effect_outbox.sql 与
-- docs/lease-fencing-idempotency-design.md §6.3 / §8 / §9 P3，不在这里重复。
--
-- **纯新增表，不动 V1 基线**（V1 的 checksum 已被应用过它的库记录）。

create table lakehouse_side_effect_outbox (
    id varchar(64) not null,
    idempotency_key varchar(200) not null,
    type varchar(32) not null,
    payload text,
    status varchar(16) not null,
    fence bigint,
    attempt integer not null,
    next_retry_at bigint,
    last_error varchar(1000),
    owner varchar(255),
    created_at bigint,
    created_by varchar(255),
    updated_at bigint,
    updated_by varchar(255),
    primary key (id)
);

create index ix_side_effect_outbox_due
       on lakehouse_side_effect_outbox (status, next_retry_at);

alter table lakehouse_side_effect_outbox
       add constraint uk_side_effect_outbox_key unique (idempotency_key);

comment on table lakehouse_side_effect_outbox is
    '外部副作用 outbox（与状态变更同事务落库，异步投递）';
comment on column lakehouse_side_effect_outbox.id is '主键（UUID）';
comment on column lakehouse_side_effect_outbox.idempotency_key is
    '幂等键（业务键，如 jobId:state；重试时不变）';
comment on column lakehouse_side_effect_outbox.type is '副作用类型（EVENT/NOTIFY/...）';
comment on column lakehouse_side_effect_outbox.payload is '投递内容（JSON）';
comment on column lakehouse_side_effect_outbox.status is
    '投递状态（NEW/SENDING/SENT/CONFIRMED/FAILED）';
comment on column lakehouse_side_effect_outbox.fence is '提交时携带的 fence（供下游校验旧代）';
comment on column lakehouse_side_effect_outbox.attempt is '已投递次数';
comment on column lakehouse_side_effect_outbox.next_retry_at is '下次可投递时刻（epoch 毫秒）';
comment on column lakehouse_side_effect_outbox.last_error is '最近一次投递失败原因（截断）';
comment on column lakehouse_side_effect_outbox.owner is
    '记录归属主体（展示与过滤用，不参与授权判定）';
comment on column lakehouse_side_effect_outbox.created_at is '创建时刻（epoch 毫秒）';
comment on column lakehouse_side_effect_outbox.created_by is '创建者主体名（写入前已按列宽归一化）';
comment on column lakehouse_side_effect_outbox.updated_at is '最后更新时刻（epoch 毫秒）';
comment on column lakehouse_side_effect_outbox.updated_by is '最后更新者主体名（写入前已按列宽归一化）';
