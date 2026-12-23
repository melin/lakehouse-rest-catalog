-- 在目标库以有 PROCESS 和 mysql.user 读取权限的 DBA 执行。替换下列三个占位值。
-- 先锁定全部历史应用账号并排空连接。只有一行更新才代表成功，禁止手工跳过。
update lakehouse_realm
set state_value = 'REPLACE_MODE'
where realm_id = 1 and realm_key = 'DEFAULT' and state_value = 'ACTIVE'
  and instance_id = 'REPLACE_UUID'
  and 'REPLACE_MODE' in ('CONTROL_V2', 'MEMBER_V2')
  and exists (select 1 from mysql.user where user = 'REPLACE_OLD' and account_locked = 'Y')
  and not exists (select 1 from mysql.user where user = 'REPLACE_OLD' and account_locked <> 'Y')
  and exists (select 1 from mysql.user where concat(user, '@', host) = current_user() and Process_priv = 'Y')
  and not exists (select 1 from information_schema.processlist
                  where id <> connection_id() and (db = database() or user = 'REPLACE_OLD'));
