# SentinelPay
<<<<<<< HEAD
An Intelligent Financial Fraud Detection &amp; Security Platform
=======

**An educational FinTech platform for transaction processing, fraud detection, and financial application security.**

SentinelPay is a portfolio project designed to demonstrate backend engineering, financial transaction integrity, machine learning, and cybersecurity through a simulated digital payment system.

The platform will allow users to perform simulated transfers, assess transactions for potential fraud, and provide authorized analysts with tools to investigate suspicious activity.

> **Disclaimer:** SentinelPay is an educational project. It does not process real payments or connect to real banking systems. Fraud scores are experimental and must not be treated as proof of criminal activity.

## Project Goals

- Build a reliable REST API for simulated financial transactions.
- Maintain consistent account balances and an auditable transaction ledger.
- Detect suspicious transaction patterns using rules and machine learning.
- Explain fraud risk assessments to support human review.
- Apply secure authentication, authorization, and API security practices.
- Demonstrate automated testing, CI pipelines, deployment, and monitoring.

## Technology Stack

| Component | Technology |
|---|---|
| Backend API | Java, Spring Boot |
| Backend build tool | Maven |
| Database | PostgreSQL |
| Database access | Spring Data JPA |
| Schema migrations | Flyway |
| AI service | Python, FastAPI |
| Machine learning | pandas, NumPy, scikit-learn |
| Model explainability | SHAP |
| Frontend | React, TypeScript |
| Testing | JUnit, Mockito, pytest |
| CI/CD | GitHub Actions |
| Containerization | Docker, Docker Compose |

Technologies will be introduced incrementally as the project develops.

## Architecture

SentinelPay uses a modular monorepo containing independently organized application components.

- **Backend service:** Owns users, accounts, transaction processing, authorization, ledger entries, and final transaction decisions.
- **AI service:** Receives transaction features, calculates fraud risk, and returns predictions and explanations.
- **Frontend:** Provides the simulated wallet interface and fraud analyst dashboard.
- **PostgreSQL:** Stores transactional data, ledger entries, risk assessments, and audit records.

The Java backend communicates with the Python service through an internal HTTP API. The backend remains responsible for financial integrity and authorization; the AI service does not directly modify account balances.

## Repository Structure

```text
sentinelpay/
├── .github/
│   └── workflows/
│       └── ci.yml
├── backend/
├── ai-service/
│   ├── app/
│   ├── tests/
│   ├── requirements.txt
│   └── requirements-ml.txt
├── frontend/
├── docs/
├── .env.example
├── .gitignore
├── docker-compose.yml
└── README.md
```

## Planned Features

1. Account creation and simulated wallet balances.
2. Secure transfer APIs and transaction history.
3. Atomic transfers and a double-entry ledger.
4. Authentication and role-based authorization.
5. Rule-based transaction risk assessment.
6. Machine-learning fraud detection and evaluation.
7. Explainable predictions and analyst investigation workflows.
8. Security testing, audit trails, and monitoring.
9. Automated testing and reproducible deployment.

## Getting Started

### Prerequisites

Install the following development tools:

- Git
- Java 21 LTS
- Maven, or use the Maven Wrapper included in the backend
- Python 3.12
- Node.js and npm (when setting up the frontend)
- PostgreSQL, or Docker for local database development

Use compatible, pinned dependency versions and keep local development and CI environments consistent.

### Backend Setup

From the repository root, enter the backend directory:

```powershell
cd backend
```

Run the application using the Maven Wrapper:

```powershell
.\mvnw.cmd spring-boot:run
```

On Linux or macOS, use:

```bash
./mvnw spring-boot:run
```

The application will require the appropriate database configuration once PostgreSQL integration is implemented.

### Python AI Service Setup

From the repository root:

```powershell
cd ai-service

py -3.12 -m venv .venv

.\.venv\Scripts\Activate.ps1

python -m pip install --upgrade pip

pip install -r requirements.txt
```

Run Python tests with:

```powershell
python -m pytest
```

The API server and model dependencies will be added as their respective components are implemented.

### Configuration

Use `.env.example` to document the environment variables required to run the application.

Create local configuration files for development and never commit credentials, private keys, API tokens, or production secrets.

## Development Workflow

The project follows a main-branch development strategy.

- `main`: Stable code that passes the required checks.
- `feature/*`: New functionality.
- `fix/*`: Bug fixes.
- `test/*`: Test improvements.
- `docs/*`: Documentation changes.
- `ci/*`: CI/CD configuration changes.

Changes should be developed on short-lived branches and merged through pull requests after review and successful CI checks.

## Testing and Continuous Integration

GitHub Actions will progressively automate:

- Java compilation and automated tests.
- Python dependency installation and tests.
- Frontend linting, type checks, and tests.
- Database integration tests.
- Dependency security checks.
- Container builds and deployment validation.

The CI pipeline will expand as new components are implemented.

## Security Principles

- Enforce authentication and authorization on protected endpoints.
- Prevent users from accessing other users' accounts or transaction records.
- Preserve transaction consistency under concurrent requests.
- Use idempotency controls to prevent duplicate transfer processing.
- Protect secrets and sensitive information.
- Record important security events and transaction state changes.
- Treat AI outputs as risk assessments rather than definitive fraud determinations.

All security testing will be performed against systems and environments authorized for testing.

## Development Status

**Current milestone:** Initial project setup.

The project is being developed incrementally. Features described above represent the intended roadmap and should not be considered implemented until their code and tests are available.

## License

A license will be added once the project's distribution and reuse terms have been selected.
>>>>>>> a7997e0 (First Commit. Project Initialization)
