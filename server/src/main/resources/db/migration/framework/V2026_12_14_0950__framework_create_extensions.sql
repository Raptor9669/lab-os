-- PostgreSQL extensions any module may use (implementation guide §6.1), in a schema of their own
-- so that no module owns them.
--
-- pg_trgm scores how alike two names are. Use its functions to rank and score rows that an
-- index has already found, never as the way to find them: its operators aren't leakproof, so
-- under row-level security PostgreSQL won't use them as index conditions, and a trigram index on a
-- tenant table does no more than its tenant_id column would.

create schema extensions;
grant usage on schema extensions to labos_app;

create extension pg_trgm schema extensions;
