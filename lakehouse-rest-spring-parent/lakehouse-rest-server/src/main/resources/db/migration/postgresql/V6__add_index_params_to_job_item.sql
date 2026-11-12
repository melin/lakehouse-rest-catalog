-- V6：优化批次明细增加索引动作参数列（按需提交的建/删索引任务）
--
-- 与 MySQL 侧同一语义，仅方言不同：自增/类型/注释写法有别。改结构仍只改实体
-- 与本增量迁移，全量快照由 scripts/gen-postgres-ddl.sh 与
-- scripts/gen-flyway-baseline.py 派生（两份共用同一份理由，不各写一遍）。
--
-- index_params_json 存放 index_build / index_drop 的按需参数，不入存储优化策略，
-- 由前端在表详情「索引」Tab 提交时显式传入，随明细落库；执行侧按动作名从这里取。

alter table lakehouse_optimization_job_item
       add column index_params_json text;

comment on column lakehouse_optimization_job_item.index_params_json is
    '索引动作（index_build/index_drop）的按需参数（JSON），不入存储优化策略';
