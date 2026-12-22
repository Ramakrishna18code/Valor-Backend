# Valor Lift Services & Maintenance Backend

For the current admin finance and customer dashboard data flow, see [Service finance and customer dashboard](docs/backend/SERVICE_FINANCE_AND_DASHBOARD.md). Record future API, persistence, and policy changes using the [documentation update guide](../DOCUMENTATION_UPDATE_GUIDE.md).

## Overview
This Spring Boot 3 backend provides the REST API and persistence layer for the Valor Lift Services & Maintenance platform.
It covers:
- JWT-based authentication and authorization
- Customer, technician, and admin workflows
- Lift registration and lifecycle management
- AMC lifecycle management
- Service request handling and tracking
- Payments, invoices, support tickets, PDF service reports, and asset documents
- Admin transactions, reports/CSV exports, roles/permissions, and audit logs
- Swagger/OpenAPI documentation
- MySQL persistence with JPA

## Service Verification and Locations

Service verification uses one cryptographically generated code per customer-owned lift. The code is stored as a BCrypt hash plus encrypted display ciphertext, is not derived from identity data, and rotates through the customer lift service-code endpoint. START and COMPLETE remain separate workflow authorizations with independent request/technician/action audit rows and three failed-attempt locks. Installation requests without a lift do not require this code. Authentication OTP and cash-payment OTP remain separate systems.

Building create/update DTOs require both latitude and longitude with valid ranges. Existing production NULL coordinates must be audited before applying a future database NOT NULL migration; no synthetic property coordinates are backfilled.

## Architecture
The backend follows a layered Spring Boot architecture:

```mermaid
flowchart LR
   Client[Mobile App / Admin Portal / Postman] --> Controller[Controller Layer]
   Controller --> Service[Service Layer]
   Service --> Repository[Repository Layer]
   Repository --> DB[(MySQL Database)]
   Controller --> DTO[Request / Response DTOs]
   Service --> Entity[Domain Entities]
   Controller --> Security[JWT Security Filter]
   Security --> Controller
```

### Layer responsibilities
- Controller layer handles HTTP endpoints and request validation.
- Service layer contains business logic and orchestration.
- Repository layer provides database access through Spring Data JPA.
- Entity classes map the business model to relational tables.
- DTOs keep API payloads separate from persistence models.
- Security components handle JWT authentication and protected routes.
- OpenAPI config exposes interactive API docs through Swagger UI.

### Real-time updates

The backend exposes an authenticated STOMP WebSocket endpoint at `/ws`. Clients authenticate with the existing JWT in the STOMP `CONNECT` `Authorization: Bearer ...` header, then subscribe to `/user/queue/valor-events`; ADMIN and SUPER_ADMIN clients may additionally subscribe to `/topic/admin`. Events are minimal invalidation notices, and clients must refetch the authoritative REST resource after receipt. The current simple broker is process-local, so multi-instance deployments require a shared STOMP broker/relay before claiming cross-instance delivery.

## Requirements
- Java 21
- Maven 3.9+
- MySQL 8.0.19 or newer (the Flyway chain uses `ALTER TABLE ... DROP CONSTRAINT`)

## Run locally
1. Ensure MySQL 8.0.19 or newer is running locally.
2. Copy `.env.example` to `.env` and fill only your local secret values:
   ```powershell
   Copy-Item .env.example .env
   ```
3. The default local database is `valor_world_dev`; the example URL includes
   `createDatabaseIfNotExist=true` so MySQL can create it when the configured
   user has permission.
4. Start the backend:
   ```powershell
   cd Valor-Backend
   mvn spring-boot:run
   ```
5. Open Swagger UI:
   ```text
   http://localhost:8081/swagger-ui.html
   ```

Spring Boot imports the local `.env` file through `spring.config.import`. Keep
`.env` local and never commit it. The dev profile can bootstrap a local
SUPER_ADMIN account when `DEV_BOOTSTRAP_ENABLED=true` and both bootstrap
credentials are present in `.env`.

### JWT and Razorpay environment configuration

Set `JWT_SECRET` to a cryptographically random value of at least 32 bytes in
each environment. For local PowerShell, generate one with:

```powershell
$bytes = New-Object byte[] 64
[Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
[Convert]::ToBase64String($bytes)
```

Changing the JWT secret invalidates all access and refresh tokens signed with
the previous secret. Store the generated value only in `.env` locally and in
the approved secret manager for UAT/production.

For both UAT and production, provision `SPRING_PROFILES_ACTIVE`, `DB_URL`,
`DB_USERNAME`, `DB_PASSWORD`, `JWT_SECRET`, `CORS_ALLOWED_ORIGINS`,
`RAZORPAY_KEY_ID`, `RAZORPAY_KEY_SECRET`, `RAZORPAY_WEBHOOK_SECRET`, and
`RAZORPAY_MODE` in the deployment environment. Use distinct database and
payment credentials per environment; never copy production credentials into
UAT. Keep only the public API base URL in frontend build configuration.

For Razorpay sandbox, set `RAZORPAY_MODE=test`, use a sandbox key ID beginning
with `rzp_test_`, set its matching key secret, and set `RAZORPAY_WEBHOOK_SECRET`
to the exact webhook signing secret configured for the Razorpay dashboard
webhook. Do not generate a substitute webhook secret: it will not validate
provider-delivered signatures. Production uses a separately approved
`RAZORPAY_MODE=live`, matching `rzp_live_` key pair, and production dashboard
webhook secret. The backend fails at startup when a partial or mode-mismatched
Razorpay configuration is supplied. Keep all secrets out of frontend variables,
logs, source control, and payment request payloads.

The production Docker image defaults to the `prod` profile and runs as a
non-root user. The production profile disables Swagger UI and API docs unless
`SPRINGDOC_ENABLED=true` is explicitly set. It also suppresses error stack
traces in HTTP responses. Each response includes `X-Request-Id`; the same ID
appears in request-scoped log lines. Pass a safe, 8-64 character
`X-Request-Id` from a trusted gateway when tracing a request, or let the
backend generate one. Do not put request bodies, Authorization headers,
provider responses, or credentials in application logs.

Spring Boot 4.1 uses the Jackson 2 compatibility module for the existing API
payloads. Keep `spring.http.converters.preferred-json-mapper=jackson2` in each
runtime profile until all request models and serialization tests are migrated
to Jackson 3. Review the resolved Maven dependency tree during release checks
and refresh the pinned Docker image digest when applying Java security updates.

### Local dev seed data

The `dev` profile can also seed sample records for local UI development:

```dotenv
DEV_SEED_SAMPLE_DATA_ENABLED=true
DEV_SEED_SAMPLE_PASSWORD=<local sample password>
```

When enabled, startup keeps the bootstrap admin account and adds five sample
customers, five sample technicians, buildings, lifts, AMCs, and service
requests if they do not already exist. This is local-only development data; do
not use it for production or shared environments.

The dev seed also creates a fuller customer demo account for end-to-end
customer-app review:

- Customer: `mgopichakradhar@gmail.com`
- Password: the local value configured in `DEV_SEED_SAMPLE_PASSWORD`
- Seeded data: 4 buildings, 12 lifts, AMC contracts, invoices, payments,
  renewal requests, service requests across lifecycle statuses, visits,
  technician assignments, completed-service feedback, and notifications.

Useful local sign-ins after seeding:

- Admin: `admin@valor.local` with `DEV_BOOTSTRAP_SUPER_ADMIN_PASSWORD`.
- Sample customers: `ananya.rao@example.com`, `vikram.menon@example.com`,
  `priya.shah@example.com`, `farhan.khan@example.com`,
  `neha.iyer@example.com`, and `mgopichakradhar@gmail.com` with
  `DEV_SEED_SAMPLE_PASSWORD`.
- Sample technicians: `tech.arjun@valor.local`, `tech.meera@valor.local`,
  `tech.kabir@valor.local`, `tech.nisha@valor.local`,
  `tech.rohan@valor.local` with `DEV_SEED_SAMPLE_PASSWORD`.

The `tech.arjun@valor.local` technician seed includes a fuller Technician app
test set: mixed assigned/on-the-way/reached/in-progress/testing/completed/
cancelled jobs, emergency and non-emergency service types, visits,
attachments, latest location rows, invoices/payments, cash OTP rows, and
notifications. Use it for local Technician screen and flow verification only.

To wipe local data and reseed from scratch, stop the backend and drop only the
local development database configured by `DB_URL`, then run `mvn spring-boot:run`.
Flyway will recreate the schema before the dev seed runs.

### Disposable verification records

Cross-repository local verification may create disposable users and related
records with emails such as `verify.customer.*@valor.local` and
`verify.tech.*@valor.local`. Do not delete production-like or sample seed data
by broad table cleanup. If the local dev database must be pristine, prefer
dropping only the local development database configured by `DB_URL` and letting
Flyway/dev seed recreate it.

## Application Flow
### Typical request flow
1. The client sends an HTTP request to a controller endpoint.
2. The controller validates the request and maps it to a DTO or entity.
3. The service layer executes the business rule for that operation.
4. The repository layer reads from or writes to MySQL.
5. The service returns the result to the controller.
6. The controller wraps the result in a response object and sends it back to the client.

### Authentication flow
1. A user signs in with email and password.
2. The authentication service verifies credentials.
3. On success, the backend returns a JWT access token.
4. The client sends the token in the `Authorization` header for protected requests.
5. The JWT filter validates the token before the request reaches secured endpoints.

### AMC and service flow
1. An admin or operator creates or updates AMC records.
2. The AMC service updates contract details, renewal dates, and status.
3. Service requests are created for lift issues, inspections, or maintenance.
4. Technicians and admins update request status as work progresses.
5. The backend stores the latest state in MySQL and exposes it through the API.

## Main API groups

The canonical API contract lives in `docs/backend/BACKEND_API_CONTRACT.md`. All active
client-facing endpoints use the `/api/v1` prefix and the standard
`{ success, message, data, status, timestamp }` response envelope.

- Authentication: `/api/v1/auth/**`
- Current user: `/api/v1/me`
- Customer profile/assets: `/api/v1/customers/me/**`
- Service requests: `/api/v1/service-requests/**`
- Service visits: `/api/v1/admin/service-visits/**`, `/api/v1/customers/me/visits`, `/api/v1/technician/me/visits`
- Notifications: `/api/v1/notifications`
- Admin operations: `/api/v1/admin/**`
- Technician app: `/api/v1/technician/me/**`
- Payments and invoices: `/api/v1/payments`, `/api/v1/invoices`
- Admin transactions and reports: `/api/v1/admin/transactions`, `/api/v1/admin/reports/{type}`
- Admin roles and audit: `/api/v1/admin/permissions`, `/api/v1/admin/roles`,
  `/api/v1/admin/audit-logs`
- Razorpay checkout/verification/webhook/refunds: `/api/v1/payments/razorpay/checkout`,
  `/api/v1/payments/razorpay/verify`,
  `/api/v1/webhooks/razorpay`, `/api/v1/payments/{id}/refunds`
- Live technician tracking: `/api/v1/technician/me/jobs/{id}/location`,
  `/api/v1/customers/me/service-requests/{id}/technician-location`
- Technician arrival verification: `/api/v1/technician/me/jobs/{id}/arrival-otp/request`,
  `/api/v1/technician/me/jobs/{id}/arrival-otp/verify`,
  `/api/v1/service-requests/{id}/arrival-otp`
- Technician payment state: `/api/v1/technician/me/jobs/{id}/payment`,
  `/api/v1/payments/cash/otp/request`, `/api/v1/payments/cash/otp/verify`
- Support tickets: `/api/v1/support-tickets`
- AMC renewal requests: `/api/v1/amc-renewal-requests`
- AMC promo cards: customer read at `/api/v1/customers/me/amc-promotions`,
  admin edit at `/api/v1/admin/amc-promotions`
- Building/Lift documents: `/api/v1/buildings/{id}/documents`, `/api/v1/lifts/{id}/documents`,
  `/api/v1/customers/me/buildings/{id}/documents`, `/api/v1/customers/me/lifts/{id}/documents`

### Technician app backend quick reference

The dedicated Technician backend reference is `docs/backend/TECHNICIAN_BACKEND.md`; the
canonical full contract is `docs/backend/BACKEND_API_CONTRACT.md`. The active Technician app
uses the following backend groups:

- Auth/session: `POST /api/v1/auth/login/technician`,
  `POST /api/v1/auth/refresh`, `POST /api/v1/auth/logout`, `GET /api/v1/me`.
- Profile/dashboard: `GET/PUT /api/v1/technician/me/profile`,
  `GET /api/v1/technician/me/dashboard`.
- Jobs/status: `GET /api/v1/technician/me/jobs`,
  `GET /api/v1/technician/me/jobs/{id}`,
  `POST /api/v1/service-requests/{id}/assignments/{assignmentId}/accept`,
  `POST /api/v1/service-requests/{id}/status`,
  `POST /api/v1/technician/me/jobs/{id}/report`.
- OTP gates: arrival OTP at
  `/api/v1/technician/me/jobs/{id}/arrival-otp/request`,
  `/api/v1/technician/me/jobs/{id}/arrival-otp/verify`, and
  `/api/v1/service-requests/{id}/arrival-otp`; completion OTP at
  `/api/v1/technician/me/jobs/{id}/completion-otp/request`,
  `/api/v1/technician/me/jobs/{id}/completion-otp/verify`, and
  `/api/v1/service-requests/{id}/completion-otp`.
- Checklist/evidence: `GET/PUT /api/v1/technician/me/jobs/{id}/checklist`,
  request attachments under `/api/v1/service-requests/{id}/attachments`, and
  private technician files under `/api/v1/technician/me/private-attachments`.
- Visits: `GET /api/v1/technician/me/visits`,
  `GET /api/v1/technician/me/visits/{id}`,
  `PUT /api/v1/technician/me/visits/{id}/status`,
  reschedule/additional/cancel visit request endpoints under the same visit.
- Maps/tracking: `POST /api/v1/technician/me/jobs/{id}/location`,
  `GET /api/v1/technician/me/jobs/{id}/location`, and customer readback at
  `GET /api/v1/customers/me/service-requests/{id}/technician-location`.
- Payment: `GET /api/v1/technician/me/jobs/{id}/payment` and cash OTP
  verification through `POST /api/v1/payments/cash/otp/verify`.
- Notifications/support: `GET /api/v1/notifications`,
  `PUT /api/v1/notifications/{id}/read`, and shared support tickets under
  `/api/v1/support-tickets`.

Technician clients receive only assignment-scoped customer/building/lift/job
data. The backend never returns customer credentials, password/token hashes, raw
OTP hashes, unrelated customer records, or fabricated route/ETA/map data.

### Local file storage

Service-request attachments are stored locally by default under
`./data/request-attachments`. Building/Lift documents are stored locally by
default under `./data/asset-documents`. These directories are local runtime
storage, not source-controlled assets. The API returns safe metadata and file
downloads; it never returns filesystem paths or storage keys.

### Payments and invoices

The backend keeps the internal payment and invoice domain as the business system
of record and extends it through a `PaymentGateway` abstraction with
`RazorpayGateway` as the current provider. Configure only environment-provided
test/live credentials when external activation begins:

```dotenv
RAZORPAY_KEY_ID=
RAZORPAY_KEY_SECRET=
RAZORPAY_WEBHOOK_SECRET=
```

Checkout creation is server-side and invoice-driven through
`POST /api/v1/payments/razorpay/checkout`; clients must not submit arbitrary
amounts. Razorpay webhook synchronization is exposed at
`POST /api/v1/webhooks/razorpay` and verifies `X-Razorpay-Signature` before
updating local payment/invoice/refund state. Refunds use
`POST /api/v1/payments/{id}/refunds`; a refund is not completed locally until
gateway/webhook state confirms it.

Provider activation remains environment-dependent. The local application can be
built and tested without purchased credentials, live Test Mode credentials, or a
public webhook endpoint; real Razorpay transactions and webhook delivery must be
validated later with provider configuration.

Webhook delivery from Razorpay requires a public HTTPS endpoint. Localhost-only
verification can test signature/idempotency behavior with simulated requests,
but it is not real Razorpay delivery.

### Admin transactions, reports, and exports

Admin/SUPER_ADMIN users can review finance movement through
`GET /api/v1/admin/transactions` and `GET /api/v1/admin/transactions/{id}`.
The transaction view is derived from existing payment and refund records; it is
not a duplicate payment system. Filters include pagination, sort, status,
customer profile, transaction type, date range, and safe search over invoice and
gateway reference identifiers.

Report endpoints are grouped under `/api/v1/admin/reports/{type}` for
`revenue`, `payments`, `invoices`, `services`, `customers`, and `technicians`.
The reports use persisted application data for payments, refunds, invoices,
service requests, visits, customers, AMC contracts, technicians and reports.
Revenue reports show gross successful payment amount, successful refunds and net
amount; no external Razorpay query or additional accounting ledger is used.

CSV export is available at `/api/v1/admin/transactions.csv` and
`/api/v1/admin/reports/{type}.csv`. Exports respect the same filters and Admin
authorization as the JSON endpoints, include safe CSV escaping, and do not
export secrets. Excel and PDF report exports are not implemented in Phase 13A.

### Admin roles, permissions, and audit log

Roles and permissions are persisted by Flyway V10 and extend the existing JWT
role model. `/api/v1/admin/permissions` and `/api/v1/admin/roles` expose the
seeded capability model. SUPER_ADMIN can update non-SUPER_ADMIN role
permissions through `/api/v1/admin/roles/{name}/permissions`; lower privileged
admins cannot grant permissions or edit themselves through this API.

The audit log is append-only through normal application mutations and can be
read through `/api/v1/admin/audit-logs` by accounts with audit-read permission.
It records actor, role, action, entity, timestamp, result, and compact safe
before/after summaries for key mutations such as staff changes, settings
updates, refund requests, role-permission changes, and finance/report exports.
Audit entries never store passwords, JWTs, refresh tokens, provider secrets,
OTP values, card data, CVV, or PIN values. No audit delete/update API exists.

Phase 1B local MySQL verification was completed on 2026-09-16 against the
existing database without reset or data deletion. Flyway showed V1-V9 successful,
including `payment_refunds`, `razorpay_webhook_events`, and
`technician_latest_locations` with the expected PK/FK/unique/check/index
metadata.

Phase 13B local MySQL verification was completed on 2026-09-17 against the same
database without reset or broad deletion. Flyway advanced the schema to V10 and
verified `roles`, `permissions`, `role_permissions`, and `audit_logs` with seeded
permissions, foreign keys, indexes, role mutation enforcement, and append-only
audit records.

Phase 1B.1 did not perform a real Razorpay Test Mode transaction or external
webhook delivery test because `RAZORPAY_KEY_ID`, `RAZORPAY_KEY_SECRET`,
`RAZORPAY_WEBHOOK_SECRET`, and a public HTTPS backend endpoint were not
configured in the local environment. Do not mark real gateway verification
complete from offline unit tests alone.

### PDF service reports

`GET /api/v1/service-requests/{id}/report.pdf` generates a PDF download from
the persisted structured service report for authorized customers, assigned or
historical technicians, and Admin/SUPER_ADMIN users. Generated PDFs are created
on request and are not committed or stored as source files.

## Code Structure
- `controller/` - HTTP API entry points
- `service/` - Business logic interfaces and implementations
- `repository/` - Spring Data JPA repositories
- `entity/` - Persistent domain models
- `dto/` - API request and response models
- `request/` - Request payload classes
- `response/` - Standard API response wrappers
- `security/` - JWT and security configuration
- `config/` - Application and OpenAPI configuration
- `exception/` - Custom exceptions and handlers

## Client integration contract

Use `http://localhost:8081` as the local API base URL. Production clients should
receive the deployed HTTPS URL through their environment configuration.

### Authentication

- Customer: `POST /api/v1/auth/register`, `POST /api/v1/auth/login/customer`,
  `POST /api/v1/auth/otp/send`, `POST /api/v1/auth/otp/verify`
- Admin: `POST /api/v1/auth/login/admin`
- Technician: `POST /api/v1/auth/login/technician`
- Refresh/logout: `POST /api/v1/auth/refresh`, `POST /api/v1/auth/logout`

Successful login returns an access token and role. Send the token on every
protected request:

```http
Authorization: Bearer <access-token>
```

All JSON responses use the common wrapper `{ success, message, data, timestamp,
status }`. The role values are `CUSTOMER`, `ADMIN`, `SUPER_ADMIN`, and
`TECHNICIAN`.

### Client responsibilities

- Admin web: dashboards, customers, technicians, buildings, lifts, AMCs,
  service assignment, payments, inventory, notifications, and reports.
- Customer app: account/profile, buildings and lifts, service-request creation
  and tracking, AMC/payment details, and notifications.
- Technician app: assigned jobs, customer/lift details, job start, job progress,
  completion, and notifications.

Swagger documentation is available at `/swagger-ui.html` after startup. Do not
point clients at the copied `Backend` folders inside another application; run and
deploy this project as the shared service.

## Phase 15 technician advanced operations

Phase 15 adds the application-level backend for technician checklists,
completion OTP gating, expanded technician profiles, and technician-private
attachments.

- Checklist templates and items are Admin/SUPER_ADMIN managed under
  `/api/v1/admin/checklist-templates`. Assigned technicians consume job
  checklists through `/api/v1/technician/me/jobs/{id}/checklist`.
- Required checklist items are validated by the backend before a service request
  can move to `COMPLETED`.
- Completion OTP values are generated by the backend, stored only as hashes,
  expire, enforce attempt limits, and are never returned in API responses or
  logs. The completion OTP sender is a no-op communication-provider
  implementation for application testing and is not connected to external
  delivery.
- Technician profiles now include profile photo URL, date of birth, gender,
  address, and emergency contact fields. Phone/email remain governed by the
  existing identity model and are not technician self-editable.
- Technician-private attachments are separate from request attachments and are
  visible only to the technician owner plus authorized Admin/SUPER_ADMIN users.
  Customers cannot access these files.

## Phase 16 advanced live tracking

The backend keeps the existing latest-location table/API and adds advanced
tracking around it:

- Each valid technician location update now writes a `technician_location_history`
  row for retention-ready history while keeping `technician_latest_locations`
  optimized for current map refreshes.
- Buildings support nullable latitude/longitude. Geofence state is evaluated only
  when real building coordinates exist; otherwise it remains unavailable.
- Geofence radius is configurable with `VALOR_TRACKING_GEOFENCE_RADIUS_METERS`.
- Route and ETA data are exposed through DTOs behind a `RoutingProvider`
  abstraction. The default provider is unconfigured and never fabricates route or
  ETA values.
- External routing credentials, provider activation, and real background/device
  validation remain later operational work.

## Technician lifecycle, arrival OTP, and cash payment

Technician status updates are shared with the customer after each successful transition. A technician may move an assigned job through `ASSIGNED`, `ACCEPTED`, `ON_THE_WAY`, `REACHED_SITE`, `DIAGNOSIS`, `REPAIR_IN_PROGRESS` or `WAITING_FOR_PARTS`, `TESTING`, and `COMPLETED`; `CANCELLED` is terminal.

After `REACHED_SITE`, the customer-facing arrival OTP becomes available. The technician must verify that OTP before moving the job into `DIAGNOSIS`. Completion still requires the structured report, required checklist responses, and completion OTP.

Quotes and invoices remain admin-owned. A customer can request cash payment only for an existing invoice; the five-minute cash OTP is then verified by the assigned technician or Admin. Successful verification marks the payment succeeded and the invoice paid. UPI/Razorpay remains gateway/webhook-authoritative and never uses the cash OTP flow.

The technician read endpoints return assignment-scoped route/location and invoice/payment state. They do not fabricate coordinates, ETAs, invoice totals, payment success, or OTP values.

## Technician registration OTP and documents

Technician self-registration generates a random four-digit OTP only in the `dev` and `test` profiles. The OTP is returned in those development responses. The send and verify endpoints reject requests in `prod`; production self-registration remains unavailable until provider-backed OTP delivery is implemented and tested. Never enable the development OTP flow in production.

Aadhaar and driving licence are stored as optional identity-number fields on the application, not as uploaded files. Registration document uploads are optional for now; Admin review may verify any supplied files later, and submission does not block when the optional upload list is empty.

## Phase 17 communication platform foundation

Phase 17 centralizes provider-independent communication records without
activating any external messaging provider.

- Communication templates, preferences, events, and per-channel messages are
  stored in the Phase 17 communication tables.
- Supported channels are `EMAIL`, `SMS`, `WHATSAPP`, and `IN_APP`.
- Delivery status uses `PENDING`, `PROCESSING`, `SENT`, `DELIVERED`, `FAILED`,
  and `CANCELLED`, with retry count, max retry count, next retry time, provider
  metadata, and safe failure reason fields.
- `EmailProvider`, `SmsProvider`, and `WhatsAppProvider` abstractions isolate
  provider implementations. The current providers are mock/development
  providers only and do not call Email, MSG91, WhatsApp, or other external APIs.
- Idempotency is based on `communication_events.idempotency_key`; retrying the
  same event key reuses the existing event/messages instead of creating
  duplicates.
- Communication logs use masked recipients and sanitized failure reasons. OTP
  plaintext, provider keys, authorization tokens, passwords, and provider
  secrets must not be logged.
- Admin visibility is exposed under `/api/v1/admin/communications`.

Real Email/SMS/WhatsApp provider credentials and delivery activation remain
deferred to a later phase.
## Phase 18 Email System

Email delivery is implemented on top of the Phase 17 communication foundation. Business services enqueue communication events; `CommunicationService` creates idempotent `EMAIL` messages, renders templates, respects communication preferences for non-mandatory messages, and sends through the provider-neutral `EmailProvider` interface.

Provider activation is deliberately deferred. The current runtime uses `MockEmailProvider` for development and tests, so no real email is delivered and no real SMTP/API vendor is selected. Future adapters should implement `EmailProvider` without exposing provider SDK models to business services.

The `mailtrap` provider adapter is available through the existing `EmailProvider` abstraction:

```env
EMAIL_PROVIDER=mailtrap
EMAIL_ENABLED=true
MAILTRAP_API_TOKEN=
MAILTRAP_SANDBOX=false
MAILTRAP_SANDBOX_ID=
EMAIL_FROM=no-reply@your-verified-domain.example
EMAIL_FROM_NAME=Valor
EMAIL_REPLY_TO=
```

Use the Mailtrap Email Sandbox while testing by setting `MAILTRAP_SANDBOX=true` and supplying `MAILTRAP_SANDBOX_ID`. Live sending requires `MAILTRAP_SANDBOX=false`, a Mailtrap API token, and a verified Mailtrap sending domain. Sent emails can be inspected at https://mailtrap.io/sending/email_logs.

Generic configuration placeholders:

```env
EMAIL_PROVIDER=mock
EMAIL_HOST=
EMAIL_PORT=
EMAIL_USERNAME=
EMAIL_PASSWORD=
EMAIL_API_KEY=
EMAIL_FROM=
EMAIL_FROM_NAME=
EMAIL_REPLY_TO=
EMAIL_ENABLED=false
APP_SET_PASSWORD_URL=http://localhost:5173/set-password
```

Email templates support subject, HTML body, plain-text fallback, sender, reply-to, template variables, provider reference, retry count, and the existing communication statuses: `PENDING`, `PROCESSING`, `SENT`, `DELIVERED`, `FAILED`, and `CANCELLED`. Retry and idempotency reuse `communication_events.idempotency_key` and `communication_messages(event_id, channel)`.

Supported backend-triggered email events include customer onboarding/set-password, service request create/status/completion/feedback, technician account/assignment/job/visit/change-decision notifications, appointment scheduled/changed/cancelled, AMC renewal request, invoice created, payment result, and admin alert template support for existing admin/report/payment alert flows.

Security rules: never email raw passwords, OTPs, hashes, provider credentials, API keys, or tokens except the one-time set-password token embedded in the configured onboarding link. Onboarding tokens are hashed at rest, expire, and are single-use. Provider failure logging is sanitized and recipient logging remains masked.

## Phases 19-21 SMS, WhatsApp, And Preferences

SMS/OTP and WhatsApp continue to use provider abstractions. `OtpProvider` owns OTP send/resend delivery, with `MockOtpProvider` active for tests/dev and a dormant `Msg91OtpProvider` adapter shape for future activation. `SmsProvider` and `WhatsAppProvider` remain behind `CommunicationService`; mock providers are the defaults, and Meta WhatsApp is available only when explicitly selected.

OTP login endpoints:

```text
POST /api/v1/auth/otp/send
POST /api/v1/auth/otp/resend
POST /api/v1/auth/otp/verify
```

OTP values are generated server-side, hashed at rest, expire according to `MSG91_OTP_EXPIRY_SECONDS`, enforce resend cooldown, hourly rate limit, wrong-attempt lockout, and masked provider metadata. OTPs, MSG91 auth keys, tokens, and provider secrets must never be logged. Dev/test responses may include the OTP for automated tests; production send remains disabled until external provider activation.

Generic placeholders:

```env
MSG91_AUTH_KEY=
MSG91_TEMPLATE_ID=
MSG91_SENDER_ID=
MSG91_OTP_EXPIRY_SECONDS=300
WHATSAPP_PROVIDER=mock
WHATSAPP_ENABLED=false
WHATSAPP_API_KEY=
WHATSAPP_TEMPLATE_ID=
WHATSAPP_NAMESPACE=
WHATSAPP_SENDER=
WHATSAPP_PHONE_NUMBER_ID=
WHATSAPP_GRAPH_API_VERSION=
WHATSAPP_ALLOWED_RECIPIENTS=
```

Communication preferences now remain in `communication_preferences` and include channel plus category switches: email, SMS, WhatsApp, in-app, OTP SMS/WhatsApp, service, billing, appointment, job, visit, system, critical alert, and report notifications. Business events enqueue provider-neutral messages and preferences decide which non-mandatory channel/category messages are created.

Real MSG91 SMS/OTP is not enabled. Meta WhatsApp Cloud API demo delivery is
available as an opt-in provider:

```env
WHATSAPP_PROVIDER=meta
WHATSAPP_ENABLED=true
WHATSAPP_API_KEY=
WHATSAPP_PHONE_NUMBER_ID=
WHATSAPP_GRAPH_API_VERSION=
WHATSAPP_ALLOWED_RECIPIENTS=+15551234567
```

Use the access token, phone-number ID, and currently supported Graph API version
shown by Meta for your test WhatsApp Business account. The allowlist is required
and limits sends to the comma-separated test recipient numbers. Store credentials
in the backend environment/secret manager, never in source control or chat.
Meta test recipients must be added in the Meta developer console. This adapter
sends free-form text, which Meta accepts only during an open customer service
window; business-initiated messages outside that window require an approved
WhatsApp message template, which this demo adapter does not send.

Failures are recorded with HTTP status only; response bodies and access tokens
are not exposed in communication history. Successful Meta message IDs are stored
as provider references. Return to `WHATSAPP_PROVIDER=mock` and disable
`WHATSAPP_ENABLED` to turn off external delivery.

## WhatsApp service booking

The admin portal's Service enquiries page can send an **approved Meta template** to a customer who has opted in. The template should ask the customer to reply `BOOK` to request lift service. A customer can also start by messaging `BOOK` to the configured business number; the website's Request Service page has a prefilled WhatsApp link. Configure that link to the same Meta business number before launch. The bot only starts on `BOOK`, so ordinary chats remain available for manual support. It collects name, building/address, service type, and issue; asks for `YES` confirmation; then creates a `SERVICE` enquiry in the existing admin queue and sends the reference. This is an enquiry awaiting staff follow-up, not a confirmed appointment. `CANCEL` stops the conversation; `NO` at confirmation starts over. For urgent incidents the bot directs the customer to call Valor.

Configure the backend with `WHATSAPP_PROVIDER=meta`, `WHATSAPP_ENABLED=true`, `WHATSAPP_API_KEY`, `WHATSAPP_PHONE_NUMBER_ID`, `WHATSAPP_GRAPH_API_VERSION`, `WHATSAPP_APP_SECRET`, and a strong `WHATSAPP_WEBHOOK_VERIFY_TOKEN`. Set `WHATSAPP_BOOKING_TEMPLATE_NAME` to a Meta-approved template with no variables, and `WHATSAPP_BOOKING_TEMPLATE_LANGUAGE` to its language code (default `en_US`). Suggested template text: “Hello from Valor Lift Service. Reply BOOK to request a service visit. Our team will contact you to arrange it.” The template and customer opt-in must be approved/recorded in the Meta business account before inviting customers. Keep all credentials in backend secrets, never in the portal.

In Meta, point the WhatsApp `messages` webhook subscription to `https://<your-backend>/api/v1/webhooks/whatsapp` and use the configured verify token. The webhook requires Meta's `X-Hub-Signature-256` HMAC signature using the app secret, ignores other phone-number IDs and delivery-status events, and deduplicates inbound message IDs. The database migration `V85__whatsapp_service_booking.sql` stores conversation state, processed message IDs, and invitation history. Staff send an invitation through `POST /api/v1/admin/whatsapp-booking/invitations` (admin authentication required) with `{"phone":"+919999999999","optInConfirmed":true}`. The portal presents the same action with an opt-in confirmation checkbox. Repeat invitations to the same number are blocked for 24 hours.

The old general notification adapter's `WHATSAPP_ALLOWED_RECIPIENTS` setting still limits that demo sender. Booking invitations and chat replies use the configured Meta business number directly; they are disabled unless the Meta booking configuration is complete. Inbound replies are free-form messages during the customer service window. An approved template is used for the initial business-initiated invitation. Delivery depends on valid Meta credentials, an approved template, an accessible HTTPS webhook, and a live WhatsApp Business phone number.

## Phase 22 Communication Event Automation

Phase 22 wires real backend domain events into the existing communication stack instead of adding another notification system. Business services publish provider-neutral automation events; after the source transaction commits, `EmailEventService` opens a separate communication transaction, applies preferences and templates through `CommunicationService`, and persists delivery records in `communication_events` and `communication_messages`.

Automated events currently include customer onboarding, service-request creation, admin critical service alerts, technician assignment/reassignment, service-request status changes, visit scheduling/rescheduling/cancellation, AMC creation/renewal, invoice creation, payment result, service completion/feedback, and report-ready admin broadcasts where those backend flows already exist.

Automation uses the same idempotency keys, retry counters, failure reasons, provider references, and statuses from Phase 17-21. Non-mandatory messages respect channel/category preferences. Mandatory onboarding/security flows keep using the safe set-password/authentication rules and never email raw passwords. Email, SMS, and MSG91 OTP providers remain mock or dormant. WhatsApp remains mock by default; Meta test delivery can be explicitly enabled as documented above.

## Profile photos

Customers and technicians can read, upload and remove their own photo with `GET`, `POST` (multipart `file`) and `DELETE /api/v1/profile/photo`. Uploads accept JPEG/PNG up to 5 MB and 25 megapixels, then store a centered 256px JPEG. Responses contain `{ dataUri: string | null }` so protected photos render without exposing a public file URL. Other accounts cannot select or retrieve the owner's photo.

Storage defaults to `./data/profile-photos`. Configure `APP_PROFILE_PHOTOS_LOCAL_ROOT` to a persistent directory in deployments; restart the updated backend before using these endpoints. No database migration is required.

## Customer service verification

Arrival and handover use separate six-digit codes. An accepted technician requests the arrival code at REACHED_SITE; the customer sees it in their service screen and receives an in-app notification. Diagnosis requires verified arrival. At TESTING, the technician requests the completion code; the customer receives another notification and shares it after testing. Completion requires the saved service report, checklist and verified completion code. SERVICE_COMPLETION_OTP_REQUIRED defaults to true.

Codes expire after ten minutes, allow three incorrect attempts and cannot be reused after verification or resend. Reassignment invalidates verification for the former assignment. Codes are visible only to the owning customer, and are never included in notification text or technician/admin responses. SMS delivery still requires activation of an external provider; service codes are delivered in the customer app.

After backend source changes, restart the running Spring Boot process to load new controllers. A server started before the profile-photo controller was built returns 404 for /api/v1/profile/photo even when the source exists.

### Site location lookup

Authenticated clients can call `GET /api/v1/locations/search?q=...` (3 to 200 characters) and `GET /api/v1/locations/reverse?latitude=...&longitude=...`. Responses contain a display address, coordinates, city, state and postcode. The default Nominatim provider uses explicit user searches, a 10-minute cache, a maximum of one uncached request per 1.1 seconds per server instance, bounded cache storage and provider timeouts. Requests inside the limit return a useful 429 response. `MAP_GEOCODER_URL` and `MAP_GEOCODER_USER_AGENT` configure the provider and application identification. For a deployment with multiple instances or heavier traffic, use a contracted/self-hosted provider or shared rate limiter; see https://operations.osmfoundation.org/policies/nominatim/.

Building coordinates are returned on job request DTOs. Existing customer building updates validate ownership and persist the service entrance selected in the app. OTP verification never bypasses required report or checklist checks; after verification, the technician app opens guided handover and then the existing completion transition.

### Unregistered lift service intake

`POST /api/v1/service-requests/unregistered` is a customer authenticated intake for a service or emergency request for another person's unregistered lift. It requires `recipientName`, a ten digit Indian `recipientPhone`, `siteAddress`, `title`, `description`, and a noninstallation `serviceType`; it also accepts the normal issue, priority, remarks, preferred date/slot, and idempotent `submissionKey` fields. Customer identity comes only from the token. Emergency priority is forced to `HIGH`. The response is the usual service request detail with a null `liftId` and structured recipient/site fields. The ordinary `POST /service-requests` contract still requires an owned lift for noninstallation work.

This intake stays `PENDING` until staff verify and register the lift under the requesting customer's profile. `PUT /api/v1/admin/service-requests/{id}/lift` with `{"liftId":123}` links one active owned lift to an unlinked pending intake. Admin and Super Admin can use it; ownership and state are checked by the server. Manual and automatic assignment skip an unlinked noninstallation intake. Migration `V87__unregistered_service_intake.sql` stores the contact/site fields and enforces the structured intake at database level. Follow the site's emergency procedure and contact local emergency services immediately if people are trapped; this intake is not an instant dispatch promise.

### Safety checklist outcomes

Admin checklist item writes accept `critical: true|false` (default false). Job item snapshots retain that flag. Technician `PUT /api/v1/technician/me/jobs/{id}/checklist/responses` accepts `outcome: PASS|FAIL|NOT_APPLICABLE` and optional `evidenceAttachmentId` for each item. Legacy `checked: true` remains a pass. A failure requires a note in `valueText` and an image attachment belonging to the same service request. A critical item cannot be marked Not Applicable. Any failed item blocks completion. A critical failure additionally sets checklist status `ESCALATED` and creates an audit event. Correcting the failed item does not clear the escalation: Admin or Super Admin must review and call `POST /api/v1/admin/checklists/{serviceRequestId}/critical-failure/clear` with a nonblank `reason`. The endpoint refuses while any failed response remains. Response changes are recorded in append only checklist history, including the failure note and photo reference. Migrations V86 and V88 add the safety fields and history table.
## Location model

Valor uses permanent building coordinates, private technician default/profile coordinates, and one immutable technician job-start location (`startLatitude`, `startLongitude`, `startedAt`). Arrival estimates are backend-authoritative and static; they use a simple configured estimate speed and the building point, without routing providers. Technician navigation opens external Google Maps. Continuous foreground/background tracking, live customer markers, geofences, polylines, and dynamic route ETA are not part of the active product flow.
# ⚠️ DESTRUCTIVE LOCAL DEVELOPMENT DATABASE RESET — NEVER RUN IN PRODUCTION OR STAGING
The local development reset and demo-seed operations are destructive. They are intended only for a positively verified loopback development database and must never be run against production, staging, a shared database, or an unknown target. They remove explicitly classified customer and technician demo data and associated local records/files while preserving Admin and Super Admin identities, roles, permissions, shared master data, pricing configuration, and Flyway history.

These operations require an explicit action, verified local database identity, a separate expected database name, an exact confirmation phrase, and an operator-supplied local-only demo password. They are not automatic application-startup behavior and must never be implemented as a Flyway migration. Demo accounts use the reserved `@valor-demo.test` namespace; their credentials are local-only and must never be deployed or written here. Local uploads are temporary development storage, not production-grade durable storage. Production must explicitly configure private durable storage.

Before using `preview`, `reset-and-seed`, `seed-if-empty`, or `delete-demo-seed`, verify the active local profile and target database privately. `preview` is read-only. `reset-and-seed` clears only the explicitly classified local customer/technician dataset before creating the deterministic demo dataset. `seed-if-empty` never clears existing data. `delete-demo-seed` selects only the exact reserved demo identities and their verified dependents. Associated files are cleaned by storage key only; an entire storage root must never be recursively deleted.

### Local signup email inbox

For local testing, use the dev profile with REGISTRATION_LOCAL_INBOX_ENABLED=true in .env. Run node scripts/local-email-inbox.cjs and open http://127.0.0.1:8025 on the same PC. Signup codes are written to the ignored .local-mailbox directory; registration still requires the one-time code. SMTP is unchanged. The local inbox is disabled when prod is active or dev is absent. Set the flag to false when using real email delivery. Never publish mailbox files.

### Isolated finance verification

`FinanceWorkflowIntegrationTest` runs on H2 by default. To run it against MySQL, set `FINANCE_TEST_JDBC_URL`, `FINANCE_TEST_DB_USERNAME`, and `FINANCE_TEST_DB_PASSWORD` in the test process. The URL guard requires a dedicated local schema named `valor_world_finance_*`. Flyway migrates that schema before the tests. The `Phase1CommerceTest#completedTechnicianCollectsCashThenAdminSeparatelyVerifiesCompanyHandover` method accepts the same opt-in override to verify customer cash OTP, technician collection, and separate admin remittance review. Use a fresh isolated schema and never point these tests at the development or production database. The suite uses synthetic amounts to exercise rules; those amounts do not configure production commission or helper policy.
