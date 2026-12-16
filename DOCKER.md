# Run SentinelPay in one Docker image

The root `Dockerfile` builds the Spring Boot backend and React frontend, then packages them with PostgreSQL and Nginx in one image. `docker-compose.yml` starts one container and keeps PostgreSQL data in a named volume.

1. Copy `.env.example` to `.env` and set a password in `POSTGRES_PASSWORD`.
2. Run `docker compose up --build -d` from the repository root.
3. Open `http://localhost:8080` (or the port set in `APP_PORT`).

The frontend is served at `/`. Requests under `/api/` and `/actuator/` are forwarded to Spring Boot on port 8080 inside the container. PostgreSQL uses port 5432 inside the container and is not published to the host. To access it manually, run:

```sh
docker compose exec app sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB"'
```

Use `docker compose logs -f app` to inspect startup and `docker compose down` to stop the container. The database volume survives `docker compose down`; `docker compose down -v` removes the database data.

The PostgreSQL user and password are created when the volume is first initialized. Changing those values in `.env` later does not update the existing database user.

The Python `ai-service` currently contains a placeholder command and is not started by this image. Once it has an API server, it can be integrated into the same container if that is still desired.

## CI (GitHub Actions)

Pull requests targeting `main` (and pushes to `main`) run `.github/workflows/ci.yml` with these checks:

- **Backend**: `./mvnw verify` (unit + Testcontainers/PostgreSQL integration tests) and a JaCoCo coverage report artifact.
- **Frontend**: `npm ci`, `npm run lint`, `npm run build` (TypeScript type-check + build), and `npm audit --audit-level=high`.
- **Security/repo checks**: dependency review (PRs), Gitleaks secret scan, CodeQL (Java/JS-TS), ShellCheck (`docker/start.sh`), Hadolint (`Dockerfile`).
- **Container smoke**: builds the image, Trivy HIGH/CRITICAL vulnerability scan, then boots the image and verifies `/`, `/actuator/health`, and that `/api/v1/accounts/me` returns `401`.

Note: the `ai-service` is a placeholder (not started by the container image yet), so AI-specific CI tests are intentionally not configured.

Enable branch protection on `main` and require the CI jobs you care about to pass before merge.