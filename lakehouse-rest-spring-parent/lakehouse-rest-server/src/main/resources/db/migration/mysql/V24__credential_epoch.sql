-- 跨实例按目录作废凭据，旧目录从第 0 代开始。
alter table lakehouse_catalog add column credential_epoch bigint default 0 not null;
