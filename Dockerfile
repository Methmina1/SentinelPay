FROM maven:3.9-eclipse-temurin-21-alpine AS backend-build
WORKDIR /build/backend
COPY backend/pom.xml ./
COPY backend/src ./src
RUN mvn -B -ntp -DskipTests package

FROM node:22-alpine AS frontend-build
WORKDIR /build/frontend
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci
COPY frontend/ ./
RUN npm run build

FROM golang:1.26-alpine AS gosu-build
RUN CGO_ENABLED=0 go install -trimpath -ldflags="-s -w" github.com/tianon/gosu@ac5dd1d74ca5

FROM postgres:17-alpine
# hadolint ignore=DL3018
RUN apk add --no-cache openjdk21-jre-headless nginx
COPY --from=gosu-build /go/bin/gosu /usr/local/bin/gosu
COPY backend/SQL/SentinelPay_Database_Schema.sql /docker-entrypoint-initdb.d/01-schema.sql
COPY --from=backend-build /build/backend/target/*.jar /opt/sentinelpay/backend.jar
COPY --from=frontend-build /build/frontend/dist/ /usr/share/nginx/html/
COPY docker/nginx.conf /etc/nginx/http.d/default.conf
COPY docker/start.sh /usr/local/bin/sentinelpay-start
RUN chmod +x /usr/local/bin/sentinelpay-start \
    && mkdir -p /run/nginx

ENV POSTGRES_DB=sentinelpay \
    POSTGRES_USER=sentinelpay \
    PGDATA=/var/lib/postgresql/data/pgdata

EXPOSE 80
HEALTHCHECK --interval=15s --timeout=5s --start-period=90s --retries=3 \
    CMD pg_isready -h 127.0.0.1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" \
    && wget -q -O /dev/null http://127.0.0.1:8080/actuator/health \
    && wget -q -O /dev/null http://127.0.0.1/

ENTRYPOINT ["/usr/local/bin/sentinelpay-start"]
