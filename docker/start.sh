#!/bin/sh
set -eu

: "${POSTGRES_DB:=sentinelpay}"
: "${POSTGRES_USER:=sentinelpay}"
export POSTGRES_DB POSTGRES_USER

export DB_URL="${DB_URL:-jdbc:postgresql://db:5432/${POSTGRES_DB}}"
export DB_USERNAME="${DB_USERNAME:-$POSTGRES_USER}"

DB_PASSWORD="${DB_PASSWORD:-${POSTGRES_PASSWORD:-}}"
if [ -z "$DB_PASSWORD" ]; then
    echo "Set DB_PASSWORD or POSTGRES_PASSWORD before starting SentinelPay" >&2
    exit 1
fi
export DB_PASSWORD

backend_pid=
nginx_pid=

shutdown() {
    trap - INT TERM
    [ -z "$nginx_pid" ] || kill -TERM "$nginx_pid" 2>/dev/null || true
    [ -z "$backend_pid" ] || kill -TERM "$backend_pid" 2>/dev/null || true
    [ -z "$backend_pid" ] || wait "$backend_pid" 2>/dev/null || true
    [ -z "$nginx_pid" ] || wait "$nginx_pid" 2>/dev/null || true
}

trap 'shutdown; exit 0' INT TERM

java -jar /opt/sentinelpay/backend.jar &
backend_pid=$!

ready=0
attempt=0
while [ "$attempt" -lt 120 ]; do
    if ! kill -0 "$backend_pid" 2>/dev/null; then
        echo "Backend stopped during startup" >&2
        shutdown
        exit 1
    fi
    if wget -q -O /dev/null http://127.0.0.1:8080/actuator/health; then
        ready=1
        break
    fi
    attempt=$((attempt + 1))
    sleep 1
done

if [ "$ready" -ne 1 ]; then
    echo "Backend did not become healthy" >&2
    shutdown
    exit 1
fi

nginx -g 'daemon off;' &
nginx_pid=$!

while kill -0 "$backend_pid" 2>/dev/null \
    && kill -0 "$nginx_pid" 2>/dev/null; do
    sleep 2
done

echo "A SentinelPay process stopped unexpectedly" >&2
shutdown
exit 1
