# Run SentinelPay with Docker Compose

The root `docker-compose.yml` runs the full local stack:

- **db**: standalone `postgres:17`, initialized with `backend/SQL/SentinelPay_Database_Schema.sql`.
- **pgadmin**: pinned `dpage/pgadmin4:9.9`, preconfigured with a `SentinelPay PostgreSQL` server entry pointing at `db:5432`. The entry uses the default `sentinelpay` database/user; update `docker/pgadmin/servers.json` if you change them.
- **app**: Spring Boot backend plus React frontend served through Nginx. The backend connects to `db` using `DB_URL`, `DB_USERNAME`, and `DB_PASSWORD`.
- **ai**: Python FastAPI service with a health endpoint. It is a placeholder for the planned fraud/risk API; no fraud scores are produced yet.

## Setup

1. Copy `.env.example` to `.env` and set `POSTGRES_PASSWORD`, `PGADMIN_PASSWORD` and `APP_JWT_SECRET` (generate one with `openssl rand -hex 32`; the backend refuses to start without it).
2. Run from the repository root:
   ```sh
   docker compose up --build -d
   ```
3. Open the application at `http://localhost:8080` (or `APP_PORT`).
4. Open pgAdmin at `http://localhost:5050` (or `PGADMIN_PORT`) and log in with `PGADMIN_EMAIL` / `PGADMIN_PASSWORD`. The SentinelPay server entry is imported from `docker/pgadmin/servers.json`; enter the `POSTGRES_PASSWORD` when prompted. Use a regular email domain for `PGADMIN_EMAIL`—pgAdmin rejects reserved domains such as `.local`.
5. Check the AI service at `http://localhost:8000/health` (or `AI_PORT`).

PostgreSQL is published on the host as `${POSTGRES_PORT:-5432}` for tools such as `psql`. Inside the Compose network the hostname is `db` and the port is always `5432`.

## Useful commands

```sh
# Service status
docker compose ps

# Logs
docker compose logs -f app
docker compose logs -f db
docker compose logs -f pgadmin
docker compose logs -f ai

# Database shell
docker compose exec db psql -U "$POSTGRES_USER" -d "$POSTGRES_DB"

# Stop (keeps data)
docker compose down

# Stop and delete database data (pgAdmin state is stored under docker/pgadmin/data)
docker compose down -v
```

The database volume survives `docker compose down`; `docker compose down -v` removes the database data. pgAdmin state is stored locally in `docker/pgadmin/data` (gitignored) and is removed only if you delete that folder. The schema is applied only when the PostgreSQL volume is first initialized. Changing credentials in `.env` later does not update an existing database user.

Local runtime artifacts are excluded from Git and Docker build contexts via `.gitignore`, `.dockerignore`, and `ai-service/.dockerignore`. In particular, `.env`, `docker/pgadmin/data/`, Python virtual environments, caches, `target/`, and `node_modules/` are not committed or sent to the builder.

## CI (GitHub Actions)

Pull requests targeting `main` (and pushes to `main`) run `.github/workflows/ci.yml` with these checks:

- **Backend**: `./mvnw verify` (unit + Testcontainers/PostgreSQL integration tests) and a JaCoCo coverage report artifact.
- **Frontend**: `npm ci`, `npm run lint`, `npm run build` (TypeScript type-check + build), and `npm audit --audit-level=high`.
- **Security/repo checks**: dependency review (PRs), Gitleaks secret scan, CodeQL (Java/JS-TS), ShellCheck (`docker/start.sh`), Hadolint (`Dockerfile`).
- **Container smoke**: builds the app and AI images, starts the full stack with Compose, and verifies `/`, `/actuator/health`, the AI `/health` endpoint, and that `/api/v1/accounts/me` returns `401`.

The AI service is a placeholder health endpoint only; it does not implement fraud detection yet, so AI-specific behavior is intentionally not tested.

Enable branch protection on `main` and require the CI jobs you care about to pass before merge.
