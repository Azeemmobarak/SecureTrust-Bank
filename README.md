# SecureTrust Bank

SecureTrust Bank is a sample banking platform built as Spring Boot microservices. It demonstrates account, card, and loan management; API gateway routing and JWT authorization; service discovery and centralized configuration; asynchronous Kafka messaging; and application observability with OpenTelemetry and Grafana LGTM.

> **Scope:** This repository is a learning/demo platform, not a production-ready banking system. It currently uses in-memory H2 databases, development-grade infrastructure defaults, and a notification consumer that logs email/SMS activity rather than delivering messages through external providers. Review the production considerations below before exposing it to users.

## Contents

- [Architecture](#architecture)
- [Services](#services)
- [REST API](#rest-api)
- [Event flow](#event-flow)
- [Technology](#technology)
- [Run locally with Docker Compose](#run-locally-with-docker-compose)
- [Build and test](#build-and-test)
- [Deploy to Kubernetes](#deploy-to-kubernetes)
- [Configuration and observability](#configuration-and-observability)
- [Repository layout](#repository-layout)
- [Security and production considerations](#security-and-production-considerations)

## Architecture

```text
                         ┌────────────────────────────┐
                         │       Client / caller      │
                         └──────────────┬─────────────┘
                                        │ HTTP :8072
                         ┌──────────────▼─────────────┐
                         │ Gateway Server             │
                         │ JWT / routes / rate limit  │
                         └──────┬────────┬────────────┘
                                │        │
                    ┌───────────▼──┐  ┌──▼──────────┐  ┌─────────────┐
                    │ Accounts     │  │ Cards       │  │ Loans       │
                    │ :8080        │  │ :9000       │  │ :8090       │
                    └────┬─────────┘  └─────────────┘  └─────────────┘
                         │
             ┌───────────┴──────────────┐
             │                          │
     ┌───────▼─────────┐         ┌──────▼────────────┐
     │ Kafka            │         │ Cards / Loans     │
     │ event messaging  │         │ service clients   │
     └───────┬──────────┘         └───────────────────┘
             │
       ┌─────▼─────────┐
       │ Message       │
       │ consumer      │
       └───────────────┘

   Config Server :8071  ── external Git-backed application configuration
   Eureka        :8070  ── service registry
   Keycloak      :7080  ── identity provider / JWT signing keys
   Redis         :6379  ── gateway rate-limiter state
   Grafana LGTM  :3000  ── dashboards; OTLP :4317 (gRPC), :4318 (HTTP)
```

The gateway routes requests to Accounts, Cards, and Loans. Accounts also composes customer details by calling Cards and Loans and publishes account-communication events to Kafka. Eureka provides service registration/discovery; Config Server retrieves service configuration from a Git repository. Applications export traces, logs, and metrics over OTLP to Grafana LGTM.

## Services

| Module | Port | Responsibility |
|---|---:|---|
| `gatewayserver` | 8072 | Public API entry point; routes requests, validates JWTs, applies gateway filters, and uses Redis for the Cards route rate limiter. |
| `accounts` | 8080 | Creates and manages customers/accounts; fetches composite customer details from Accounts, Cards, and Loans; publishes communication events. |
| `cards` | 9000 | Creates, fetches, updates, and deletes cards associated with a customer's mobile number. |
| `loans` | 8090 | Creates, fetches, updates, and deletes loans associated with a customer's mobile number. |
| `configserver` | 8071 | Spring Cloud Config Server backed by the Git repository configured in `configserver/src/main/resources/application.yml`. |
| `eurekaserver` | 8070 | Eureka service registry used by service clients and gateway routes. |
| `message` | 9010 | Kafka consumer/processor for account communication events. It currently logs simulated email/SMS messages; it does not call an email or SMS provider. |

The Compose and Kubernetes setups also include Kafka, Redis, Keycloak, and Grafana LGTM. The `accounts`, `cards`, and `loans` services each use Spring Data JPA and the H2 database in their checked-in application configuration; H2 is configured as an in-memory database and is not durable across restarts.

## REST API

The Accounts, Cards, and Loans controllers expose JSON endpoints under `/api`. In Docker Compose, the application services are internal to the Compose network; access them through the gateway on `http://localhost:8072`.

| Service | Method | Path | Purpose |
|---|---|---|---|
| Accounts | `POST` | `/api/create` | Create a customer and account. Accepts a `CustomerDto` JSON body. |
| Accounts | `GET` | `/api/fetch?mobileNumber={10-digit-number}` | Fetch a customer and account by mobile number. |
| Accounts | `PUT` | `/api/update` | Update customer/account details. Accepts a `CustomerDto` JSON body. |
| Accounts | `DELETE` | `/api/delete?mobileNumber={10-digit-number}` | Delete the account and its customer record. |
| Accounts | `GET` | `/api/fetchCustomerDetails?mobileNumber={10-digit-number}` | Fetch customer/account details together with Cards and Loans data. |
| Cards | `POST` | `/api/create?mobileNumber={10-digit-number}` | Create a card for a mobile number. |
| Cards | `GET` | `/api/fetch?mobileNumber={10-digit-number}` | Fetch card details. |
| Cards | `PUT` | `/api/update` | Update card details. Accepts a `CardsDto` JSON body. |
| Cards | `DELETE` | `/api/delete?mobileNumber={10-digit-number}` | Delete card details. |
| Loans | `POST` | `/api/create?mobileNumber={10-digit-number}` | Create a loan for a mobile number. |
| Loans | `GET` | `/api/fetch?mobileNumber={10-digit-number}` | Fetch loan details. |
| Loans | `PUT` | `/api/update` | Update loan details. Accepts a `LoansDto` JSON body. |
| Loans | `DELETE` | `/api/delete?mobileNumber={10-digit-number}` | Delete loan details. |
| Accounts, Cards, Loans | `GET` | `/api/build-info` | Return build version. |
| Accounts, Cards, Loans | `GET` | `/api/java-version` | Return the service's `JAVA_HOME` property. |
| Accounts, Cards, Loans | `GET` | `/api/contact-info` | Return configured service contact details. |

The gateway routes and strips these prefixes before forwarding to the service:

| Gateway path | Destination |
|---|---|
| `/securetrustbank/accounts/**` | Accounts |
| `/securetrustbank/cards/**` | Cards |
| `/securetrustbank/loans/**` | Loans |

For example, the account creation route is `POST http://localhost:8072/securetrustbank/accounts/api/create`. The gateway's security configuration currently permits all `GET` requests. Non-GET requests to the Accounts, Cards, and Loans route prefixes require JWT realm roles `ACCOUNTS`, `CARDS`, and `LOANS`, respectively. Confirm this policy matches your deployment's intended access controls before using the gateway outside a trusted environment.

The business controllers are annotated for OpenAPI. When calling a service directly, Springdoc's Swagger UI is generally available at `/swagger-ui/index.html` and its specification at `/v3/api-docs`, subject to service configuration and network access.

## Event flow

1. Accounts publishes a communication event to Kafka topic `send-communication` after creating an account.
2. Message consumes that topic, logs the simulated email/SMS operation, and publishes its result to `communication-sent`.
3. Accounts consumes `communication-sent` and updates the account's communication status.

This is implemented with Spring Cloud Stream and the Kafka binder. RabbitMQ configuration is not the active messaging implementation.

## Technology

- Java 25 and Maven Wrapper
- Spring Boot and Spring Cloud (versions are declared per module in each `pom.xml`)
- Spring Web MVC for business services; Spring Cloud Gateway WebFlux for the gateway
- Spring Data JPA, Hibernate, and H2
- Spring Cloud Config and Netflix Eureka
- Spring Cloud Stream with Apache Kafka
- Spring Security OAuth2 Resource Server and Keycloak JWTs
- Resilience4j circuit breaker, retry, rate limiter, and bulkhead features where configured
- Micrometer/OpenTelemetry, OTLP, Grafana LGTM
- Docker Compose, Kubernetes manifests, and Helm charts

## Run locally with Docker Compose

### Prerequisites

- Docker Desktop or Docker Engine with the Docker Compose plugin
- Java 25 and Maven (the Maven Wrapper is included in each Java module)
- Access to the Config Server's Git-backed configuration repository

### Start the stack

From the repository root, run:

```powershell
Set-Location .\docker-compose
docker compose up -d
docker compose ps
```

The Compose file starts Kafka, Keycloak, Redis, Grafana LGTM, Config Server, Eureka, Accounts, Cards, Loans, Message, and Gateway Server. The application images default to tag `v8`; `IMAGE_TAG` and the Spring profile can be set in `docker-compose/.env`.

Useful local URLs:

| Component | URL |
|---|---|
| Gateway | `http://localhost:8072` |
| Config Server | `http://localhost:8071` |
| Eureka dashboard | `http://localhost:8070` |
| Keycloak | `http://localhost:7080` |
| Grafana LGTM | `http://localhost:3000` |
| Kafka (host listener) | `localhost:9092` |
| Redis | `localhost:6379` |

Accounts, Cards, Loans, and Message are not published on host ports in the Compose file. Use the gateway for business API calls. Keycloak's initial local admin defaults are development-only; replace them before any shared deployment.

Check service startup and logs:

```powershell
docker compose ps
docker compose logs -f gatewayserver
docker compose logs -f accounts
```

Stop the stack (persistent named data volumes are retained unless explicitly removed):

```powershell
docker compose down
```

The current Compose definition uses Kafka. Some explanatory text in `docker-compose/README.md` still describes the older RabbitMQ setup; use `docker-compose/docker-compose.yml` and `docker-compose/common-config.yml` as the source of truth.

## Build and test

Run tests for an individual module from its directory:

```powershell
Set-Location .\accounts
.\mvnw.cmd test
```

Repeat for `cards`, `loans`, `configserver`, `eurekaserver`, `gatewayserver`, and `message`. Each module has its own Maven project and wrapper.

The repository build helper currently builds the four modules `configserver`, `accounts`, `loans`, and `cards`:

```powershell
Set-Location <repository-root>
.\build-script\build-images.cmd
```

The helper supports selecting those service names, parallel builds, and an optional `--push` flag; see [`build-script/README.md`](build-script/README.md). Each module's Maven configuration also contains a Jib image target. The Compose stack references images for all seven application services, so ensure images for `eurekaserver`, `gatewayserver`, and `message` are available at the configured registry/tag before starting a fresh stack.

## Deploy to Kubernetes

The repository includes two deployment approaches:

- `kubernetes/` contains plain Kubernetes YAML for the namespace, shared config/secrets, infrastructure, and seven application services. The explanatory guides are in [`kubernetes/ documents/README.md`](kubernetes/%20documents/README.md).
- `helm-securetrustbank/` contains a shared library chart, one chart per service, an umbrella platform chart, and QA/production values. See [`helm-securetrustbank/README.md`](helm-securetrustbank/README.md) for intended chart usage and environment details.

The Kubernetes setup includes Config Server, Eureka, Accounts, Loans, Cards, Message, and Gateway Server plus Kafka, Redis, Keycloak, and Grafana LGTM. The checked-in Kubernetes manifests use a single replica per service; the Helm production values increase replicas for Accounts, Cards, Loans, and Gateway Server. The platform currently has no persistent volumes for stateful infrastructure, so data stored inside Kafka/Grafana/Keycloak containers may be lost when pods are recreated.

> **Helm validation required:** the current files under `helm-securetrustbank/**/templates/` contain template delimiters written as `{ { ... } }` rather than Helm's required `{{ ... }}`. The charts will not render correctly until these delimiters are corrected and the charts are validated with `helm lint` and `helm template`. Do not rely on the Helm deployment instructions until then.

## Configuration and observability

- Config Server is configured to clone a Git-backed configuration repository at startup. Check its application configuration and network access if services cannot obtain their externalized settings.
- The repository includes `default`, `qa`, and `prod` configuration files for Accounts, Cards, and Loans under `configserver/src/main/resources/config/`; the Config Server's active backend is configured in `configserver/src/main/resources/application.yml`.
- Docker Compose wires service dependencies and OTLP endpoints in `docker-compose/common-config.yml`.
- Kubernetes shared service settings are in `kubernetes/01_configmaps.yml`; environment-specific Helm values are under `helm-securetrustbank/securetrustbank-platform/values/`.
- Application services expose Spring Boot Actuator health/readiness endpoints. Local service ports are listed above; the gateway port is 8072.
- Traces, logs, and metrics are exported to Grafana LGTM using OTLP HTTP on port 4318 (and OTLP gRPC on 4317 is exposed by the LGTM container).
- Gateway responses include an `X-Trace-Id` header when a current tracing span is available. Gateway request logging includes duration and status.
- A Grafana dashboard definition is provided at [`grafana/dashboard/securetrustbank-microservices-dashboard.json`](grafana/dashboard/securetrustbank-microservices-dashboard.json).

## Repository layout

```text
accounts/                 Customer and account APIs
cards/                    Card management API
loans/                    Loan management API
configserver/             Git-backed Spring Cloud Config Server
eurekaserver/             Eureka service registry
gatewayserver/            API routing, JWT authorization, filters
message/                  Kafka communication-event processor
docker-compose/           Local multi-container stack and shared config
kubernetes/               Kubernetes manifests and deployment guides
helm-securetrustbank/     Helm service and platform charts
grafana/dashboard/        LGTM dashboard JSON
build-script/             Multi-module image build helper
```

## Security and production considerations

Before using this project beyond local development:

- Replace development Keycloak credentials and the checked-in Config Server encryption-key value; keep real credentials and keys in a secret manager, not source control.
- Restrict Actuator exposure. Several services currently configure broad endpoint exposure, which should not be publicly reachable.
- Revisit gateway authorization: the current configuration permits all `GET` requests, while write requests use realm-role checks.
- Replace H2 in-memory persistence with a durable database, and add backups, migrations, and appropriate transaction and data-retention policies.
- Configure TLS, production-grade Keycloak settings, least-privilege identities, resource policies, and secret rotation.
- Add persistent storage and an appropriate availability/replication strategy for Kafka, Redis, Keycloak, and observability data.
- Integrate a real email/SMS provider if external notifications are required.
- Validate the Kubernetes/Helm deployment artifacts and all environment-specific settings before deployment.

## Additional documentation

- [Docker Compose guide](docker-compose/README.md)
- [Kubernetes guide](kubernetes/%20documents/README.md)
- [Helm guide](helm-securetrustbank/README.md)
- [Image build helper](build-script/README.md)
