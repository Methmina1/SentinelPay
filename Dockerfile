FROM maven:3.9-eclipse-temurin-21-alpine AS backend-build
WORKDIR /build/backend
COPY backend/pom.xml ./
COPY backend/src ./src
# hadolint ignore=DL3018
RUN apk add --no-cache ca-certificates \
    && update-ca-certificates \
    && mvn -B -ntp -DskipTests package

FROM node:22-alpine AS frontend-build
WORKDIR /build/frontend
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci
COPY frontend/ ./
RUN npm run build

FROM golang:1.26-alpine AS gosu-build
RUN CGO_ENABLED=0 go install -trimpath -ldflags="-s -w" github.com/tianon/gosu@ac5dd1d74ca5

FROM eclipse-temurin:21-jre-alpine
# hadolint ignore=DL3018
RUN apk upgrade --no-cache \
    && apk add --no-cache nginx
COPY --from=gosu-build /go/bin/gosu /usr/local/bin/gosu
COPY --from=backend-build /build/backend/target/*.jar /opt/sentinelpay/backend.jar
COPY --from=frontend-build /build/frontend/dist/ /usr/share/nginx/html/
COPY docker/nginx.conf /etc/nginx/http.d/default.conf
COPY docker/start.sh /usr/local/bin/sentinelpay-start
RUN chmod +x /usr/local/bin/sentinelpay-start \
    && mkdir -p /run/nginx

EXPOSE 80
HEALTHCHECK --interval=15s --timeout=5s --start-period=90s --retries=3 CMD ["sh","-c","wget -q -O /dev/null http://127.0.0.1:8080/actuator/health && wget -q -O /dev/null http://127.0.0.1/"]
ENTRYPOINT ["/usr/local/bin/sentinelpay-start"]
