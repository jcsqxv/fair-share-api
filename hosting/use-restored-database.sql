-- Puts a restored database in place of the one in use, which is kept as NAME_before_restore.
-- Run by the database's admin user: psql ... -v database=NAME -f hosting/use-restored-database.sql
-- It closes the app's own connections, whose user has the database's name. If someone else is connected, renaming
-- fails: close that connection and run this again.
ALTER DATABASE :"database" WITH ALLOW_CONNECTIONS false;
SELECT count(pg_terminate_backend(pid)) AS closed_connections FROM pg_stat_activity
  WHERE datname = :'database' AND usename = :'database';
SELECT pg_sleep(1);
SELECT :'database' || '_before_restore' AS before, :'database' || '_restored' AS restored \gset
ALTER DATABASE :"database" RENAME TO :"before";
ALTER DATABASE :"restored" RENAME TO :"database";
REVOKE CONNECT ON DATABASE :"database" FROM PUBLIC;
ALTER DATABASE :"before" WITH ALLOW_CONNECTIONS true;
