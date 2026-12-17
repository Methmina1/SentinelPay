from fastapi import FastAPI

app = FastAPI(title="SentinelPay AI service")


@app.get("/health")
def health() -> dict[str, str]:
    return {"status": "ok"}


@app.get("/")
def root() -> dict[str, str]:
    return {"service": "ai-service", "status": "placeholder"}


def main() -> None:
    print("Hello from ai-service!")


if __name__ == "__main__":
    main()
