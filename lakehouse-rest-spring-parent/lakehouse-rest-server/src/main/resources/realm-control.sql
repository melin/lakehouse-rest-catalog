create table if not exists lakehouse_realm_directory (
    realm_id bigint primary key,
    instance_id varchar(36) not null,
    realm_key varchar(63) not null unique,
    store_id varchar(36) not null unique,
    state_value varchar(20) not null,
    realm_revision bigint not null
);
create table if not exists lakehouse_realm_operation (
    request_hash varchar(64) primary key,
    payload_hash varchar(64) not null,
    realm_id bigint not null,
    operation_name varchar(24) not null,
    operator_hash varchar(64) not null,
    recorded_at bigint not null,
    result_json text not null,
    foreign key (realm_id) references lakehouse_realm_directory(realm_id)
);
create table if not exists lakehouse_realm_route (
    realm_id bigint primary key,
    gateway_host varchar(253) not null unique,
    foreign key (realm_id) references lakehouse_realm_directory(realm_id)
);
