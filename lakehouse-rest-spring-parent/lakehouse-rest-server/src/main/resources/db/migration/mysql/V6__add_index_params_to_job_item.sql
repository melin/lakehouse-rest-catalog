-- V6：优化批次明细增加索引动作参数列（按需提交的建/删索引任务）
--
-- index_params_json 存放 index_build / index_drop 的按需参数
-- （index-column / index-type / partitions / options / dry-run），这些参数不入
-- 存储优化策略，由前端在表详情「索引」Tab 提交时显式传入，随明细落库到这里；
-- 执行侧拉取清单时按动作名从这里取，而不是走 OptimizationConfigResolver 的
-- 三项策略参数回路。索引任务复用优化任务的落库/提交/回调机制，参数走这一列。
--
-- **纯新增列，不动 V1 基线（V1 的 checksum 已被应用过它的库记录，内容一变，
-- 那些库会以 checksum mismatch 拒绝启动）。

alter table lakehouse_optimization_job_item
       add column index_params_json text
       comment '索引动作（index_build/index_drop）的按需参数（JSON），不入存储优化策略';
