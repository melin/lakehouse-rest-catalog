create table lakehouse_oauth_binding (
    binding_key varchar(64) not null primary key,
    payload_json text not null,
    lock_version bigint not null,
    realm_id bigint default 1 not null check (realm_id = 1)
);
