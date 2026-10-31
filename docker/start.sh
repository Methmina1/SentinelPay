#!/bin/sh
set -eu

: "${POSTGRES_PASSWORD:?Set POSTGRES_PASSWORD before starting SentinelPay}"
export POSTGRES_DB="${POSTGRES_DB:-sentinelpay}"
export POSTGRES_USER="${POSTGRES_USER:-sentinelpay}"
export DB_URL="${DB_URL:-jdbc:postgresql://127.0.0.1:5432/${POSTGRES_DB}}"
export DB_USERNAME="${DB_USERNAME:-$POSTGRES_USER}"
export DB_PASSWORD="${DB_PASSWORD:-$POSTGRES_PASSWORD}"

postgres_pid=
backend_pid=
nginx_pid=

shutdown() {
    trap - INT TERM
    [ -z "$nginx_pid" ] || kill -TERM "$nginx_pid" 2>/dev/null || true
    [ -z "$backend_pid" ] || kill -TERM "$backend_pid" 2>/dev/null || true
    [ -z "$backend_pid" ] || wait "$backend_pid" 2>/dev/null || true
    [ -z "$postgres_pid" ] || kill -INT "$postgres_pid" 2>/dev/null || true
    [ -z "$nginx_pid" ] || wait "$nginx_pid" 2>/dev/null || true
    [ -z "$postgres_pid" ] || wait "$postgres_pid" 2>/dev/null || true
}

trap 'shutdown; exit 0' INT TERM

docker-entrypoint.sh postgres &
postgres_pid=$!

ready=0
attempt=0
while [ "$attempt" -lt 120 ]; do
    if ! kill -0 "$postgres_pid" 2>/dev/null; then
        echo "PostgreSQL stopped during startup" >&2
        wait "$postgres_pid" || true
        exit 1
    fi
    if pg_isready -q -h 127.0.0.1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"; then
        ready=1
        break
    fi
    attempt=$((attempt + 1))
    sleep 1
done

if [ "$ready" -ne 1 ]; then
    echo "PostgreSQL did not become ready" >&2
    shutdown
    exit 1
fi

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

while kill -0 "$postgres_pid" 2>/dev/null \
    && kill -0 "$backend_pid" 2>/dev/null \
    && kill -0 "$nginx_pid" 2>/dev/null; do
    sleep 2
done

echo "A SentinelPay process stopped unexpectedly" >&2
shutdown
exit 1
