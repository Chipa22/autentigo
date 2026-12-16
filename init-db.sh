#!/bin/sh

set -eu

admin_user="${POSTGRES_USER:-postgres}"
admin_db="${POSTGRES_DB:-$admin_user}"

provision_database() {
	SERVICE_DB_USER="$1" SERVICE_DB_PASSWORD="$2" SERVICE_DB_NAME="$3" \
		psql -v ON_ERROR_STOP=1 --username "$admin_user" --dbname "$admin_db" <<-'EOSQL'
		\getenv service_user SERVICE_DB_USER
		\getenv service_password SERVICE_DB_PASSWORD
		\getenv service_db SERVICE_DB_NAME
		SELECT format('CREATE ROLE %I LOGIN PASSWORD %L', :'service_user', :'service_password')
		WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = :'service_user')
		\gexec
		SELECT format('CREATE DATABASE %I OWNER %I', :'service_db', :'service_user')
		WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname = :'service_db')
		\gexec
	EOSQL
}

provision_database "$AUTENTIGO_POSTGRES_USER" "$AUTENTIGO_POSTGRES_PASSWORD" "$AUTENTIGO_POSTGRES_DB"
