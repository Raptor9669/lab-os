-- Tables that frameworks own (implementation guide §6.3: global tables). No module reads them
-- through jOOQ, and none holds patient data. The DDL follows each library's own PostgreSQL script.

create schema if not exists framework;
grant usage on schema framework to labos_app;

-- Spring Modulith event publication registry: our transactional outbox (implementation guide §5.4).
-- Taken from spring-modulith-events-jdbc 2.2, schemas/v2/schema-postgresql.sql.
create table framework.event_publication (
  id                     uuid not null,
  listener_id            text not null,
  event_type             text not null,
  serialized_event       text not null,
  publication_date       timestamp with time zone not null,
  completion_date        timestamp with time zone,
  status                 text,
  completion_attempts    int,
  last_resubmission_date timestamp with time zone,
  primary key (id)
);
create index event_publication_serialized_event_hash_idx on framework.event_publication using hash (serialized_event);
create index event_publication_by_completion_date_idx on framework.event_publication (completion_date);

-- db-scheduler (implementation guide §5.5). Taken from db-scheduler 17.3, postgresql_tables.sql.
create table framework.scheduled_tasks (
  task_name            text not null,
  task_instance        text not null,
  task_data            bytea,
  execution_time       timestamp with time zone not null,
  picked               boolean not null,
  picked_by            text,
  last_success         timestamp with time zone,
  last_failure         timestamp with time zone,
  consecutive_failures int,
  last_heartbeat       timestamp with time zone,
  version              bigint not null,
  priority             smallint,
  primary key (task_name, task_instance)
);
create index scheduled_tasks_execution_time_idx on framework.scheduled_tasks (execution_time);
create index scheduled_tasks_last_heartbeat_idx on framework.scheduled_tasks (last_heartbeat);
create index scheduled_tasks_priority_execution_time_idx on framework.scheduled_tasks (priority desc, execution_time asc);

-- Spring Session JDBC: server-side browser sessions (implementation guide §8.2).
-- Taken from spring-session-jdbc 4.2, schema-postgresql.sql.
create table framework.spring_session (
  primary_id            char(36) not null,
  session_id            char(36) not null,
  creation_time         bigint not null,
  last_access_time      bigint not null,
  max_inactive_interval int not null,
  expiry_time           bigint not null,
  principal_name        varchar(100),
  constraint spring_session_pk primary key (primary_id)
);
create unique index spring_session_ix1 on framework.spring_session (session_id);
create index spring_session_ix2 on framework.spring_session (expiry_time);
create index spring_session_ix3 on framework.spring_session (principal_name);

create table framework.spring_session_attributes (
  session_primary_id char(36) not null,
  attribute_name     varchar(200) not null,
  attribute_bytes    bytea not null,
  constraint spring_session_attributes_pk primary key (session_primary_id, attribute_name),
  constraint spring_session_attributes_fk foreign key (session_primary_id)
    references framework.spring_session (primary_id) on delete cascade
);

-- The frameworks delete their own rows: completed publications, finished one-off tasks and
-- expired sessions. Flyway's history table stays out of the application's reach.
grant select, insert, update, delete on
  framework.event_publication,
  framework.scheduled_tasks,
  framework.spring_session,
  framework.spring_session_attributes
to labos_app;
