-- V7：外部副作用 outbox（事件投递的「意图先落库」）
--
-- 解决的是「状态已终态、副作用没发」这个窗口：终态 CAS 提交了、进程在发事件前被杀，
-- 或监听器抛异常被吞掉——两种都不报错，事后也查不出。做法是把「要发什么」
-- 与状态变更写在同一个事务里，再由独立节拍投递。
-- 详见 docs/lease-fencing-idempotency-design.md §6.3 / §8 / §9 P3。
--
-- **纯新增表，不动 V1 基线**（V1 的 checksum 已被应用过它的库记录，内容一变，
-- 那些库会以 checksum mismatch 拒绝启动）。
--
-- 唯一键用业务键（如 jobId:state）：重试时键不变，因此「同一次副作用」只会有一行；
-- 用「执行实例 id」当键的话，重试换了 id，两次都会被当成新请求。
-- 保留天数为 7 天（lakehouse.rest.event.outbox-retention-days），由投递节拍顺手清理。

create table lakehouse_side_effect_outbox (
    id varchar(64) not null comment '主键（UUID）',
    idempotency_key varchar(200) not null comment '幂等键（业务键，如 jobId:state；重试时不变）',
    type varchar(32) not null comment '副作用类型（EVENT/NOTIFY/...）',
    payload text comment '投递内容（JSON）',
    status varchar(16) not null comment '投递状态（NEW/SENDING/SENT/CONFIRMED/FAILED）',
    fence bigint comment '提交时携带的 fence（供下游校验旧代）',
    attempt integer not null comment '已投递次数',
    next_retry_at bigint comment '下次可投递时刻（epoch 毫秒）',
    last_error varchar(1000) comment '最近一次投递失败原因（截断）',
    owner varchar(255) comment '记录归属主体（展示与过滤用，不参与授权判定）',
    created_at bigint comment '创建时刻（epoch 毫秒）',
    created_by varchar(255) comment '创建者主体名（写入前已按列宽归一化）',
    updated_at bigint comment '最后更新时刻（epoch 毫秒）',
    updated_by varchar(255) comment '最后更新者主体名（写入前已按列宽归一化）',
    primary key (id)
) comment='外部副作用 outbox（与状态变更同事务落库，异步投递）' engine=InnoDB;

-- 投递节拍按 (status, next_retry_at) 捞到期行，退避重排也走同一个索引
create index ix_side_effect_outbox_due
       on lakehouse_side_effect_outbox (status, next_retry_at);

alter table lakehouse_side_effect_outbox
       add constraint uk_side_effect_outbox_key unique (idempotency_key);
