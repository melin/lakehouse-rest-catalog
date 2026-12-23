-- 在目标库以 DBA 执行。替换下列三个占位值。先将全部历史应用角色设为 NOLOGIN 并排空连接。
-- 仅更新一行才代表成功。不要在长事务内复用统计快照。
update lakehouse_realm
set state_value = 'REPLACE_MODE'
where realm_id = 1 and realm_key = 'DEFAULT' and state_value = 'ACTIVE'
  and instance_id = 'REPLACE_UUID'
  and 'REPLACE_MODE' in ('CONTROL_V2', 'MEMBER_V2')
  and exists (select 1 from pg_roles where rolname = 'REPLACE_OLD' and not rolcanlogin)
  and exists (select 1 from pg_roles where rolname = current_user and rolsuper)
  and not exists (select 1 from pg_stat_activity
                  where pid <> pg_backend_pid() and (datname = current_database() or usename = 'REPLACE_OLD'));
