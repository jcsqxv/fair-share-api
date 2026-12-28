-- One database and one user each for the API and Keycloak; a database and its user have the same name.
-- Run once, as the database's admin user: psql ... -v api=NAME -v keycloak=NAME -f hosting/create-databases.sql
-- Then give both users a password with \password, which doesn't leave it in any history.
CREATE ROLE :"api" LOGIN;
CREATE ROLE :"keycloak" LOGIN;

-- The admin user isn't a superuser, so it must belong to a role to give it a database
GRANT :"api" TO CURRENT_USER;
GRANT :"keycloak" TO CURRENT_USER;
CREATE DATABASE :"api" OWNER :"api";
CREATE DATABASE :"keycloak" OWNER :"keycloak";

-- Neither can open the other's database
REVOKE CONNECT ON DATABASE :"api" FROM PUBLIC;
REVOKE CONNECT ON DATABASE :"keycloak" FROM PUBLIC;
