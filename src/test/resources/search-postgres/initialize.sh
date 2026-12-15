#!/bin/sh
set -eu
psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres <<'SQL'
CREATE ROLE bdc_dp_owner NOLOGIN;
CREATE ROLE api_public NOLOGIN;
CREATE ROLE api_counting NOLOGIN;
CREATE ROLE api_search NOLOGIN;
CREATE ROLE rebuild_job NOLOGIN;
CREATE ROLE clearinghouse NOLOGIN;
CREATE ROLE deploy_migrations NOLOGIN;
CREATE ROLE middleware LOGIN NOINHERIT PASSWORD 'fixture';
GRANT api_public,api_counting TO middleware WITH INHERIT FALSE,SET TRUE;
CREATE DATABASE bdc_dp_hm_index OWNER bdc_dp_owner;
CREATE DATABASE bdc_dp_metadata OWNER bdc_dp_owner;
REVOKE ALL ON DATABASE bdc_dp_hm_index,bdc_dp_metadata FROM PUBLIC;
GRANT CONNECT ON DATABASE bdc_dp_hm_index,bdc_dp_metadata TO middleware;
SQL
psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname bdc_dp_hm_index -f /fixtures/hm_index.sql
psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname bdc_dp_metadata -f /fixtures/metadata.sql
psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname bdc_dp_hm_index -f /fixtures/index-fixture.sql
psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname bdc_dp_metadata -f /fixtures/metadata-fixture.sql
