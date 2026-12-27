-- For the development database only. A real environment creates these two roles with its own passwords.
CREATE ROLE jewel_owner LOGIN PASSWORD 'dev-only-owner' NOSUPERUSER NOBYPASSRLS;
CREATE ROLE jewel_app LOGIN PASSWORD 'dev-only-app' NOSUPERUSER NOBYPASSRLS;
ALTER SCHEMA public OWNER TO jewel_owner;
