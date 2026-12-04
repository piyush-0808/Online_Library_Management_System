# Library Management System

A Java Swing/AWT desktop client for a library-management application. User-facing operations are sent as JSON over HTTPS to a Jakarta Servlet backend running on Apache Tomcat. The backend uses the shared service and DAO layers to apply business rules and access MySQL through JDBC.

> This repository is an academic project. Build and test success does not by itself establish production readiness or a complete security review.

## Highlights

- Separate desktop and backend builds using Apache Ant; the desktop remains an executable JAR and the backend is a WAR.
- Role-scoped librarian and member workflows, with identity derived from the backend HTTP session.
- Shared Java service, DAO, model, and business-rule code reused by the servlet backend.
- PBKDF2 password hashing for current accounts, with verification and upgrade support for legacy hashes.
- Transactional circulation and fine-payment operations, plus per-book application locks and database row locking for issue/return paths.
- Unit-test targets for desktop logic and backend API/security behavior.

## Features

### Librarian

- Dashboard statistics and reports for circulation and fine collection.
- Add, update, search, and remove books; manage member registrations and account statuses.
- Issue and return books, view circulation records, manage reservations, and record partial or full fine payments.

### Member

- Register for an account, which remains pending until approved.
- Search the catalogue, view a personal profile, current issues, borrowing history, fines, and reservations.
- Reserve an unavailable book when eligible and cancel an owned reservation.

The backend checks current account status and role. Member endpoints scope records to the authenticated member rather than accepting a client-selected identity. Exact endpoint rules are listed under [API](#api).

## Screenshots

No verified application screenshots are currently checked into this repository. Add genuine screenshots here when they are available; no mock screenshots are presented as running application screens.

## System Architecture

```mermaid
flowchart LR
  UI[ Swing/AWT desktop UI ] --> CLIENT[Java HttpClient<br/>JSON, session cookie, CSRF]
  CLIENT -->|HTTPS| TOMCAT[Apache Tomcat 10.1<br/>Jakarta Servlet 6.0]
  TOMCAT --> API[Servlet API layer<br/>validation, DTOs, authorization]
  API --> SERVICE[Shared service layer]
  SERVICE --> DAO[Shared DAO layer]
  DAO --> JDBC[JDBC / DBConnection]
  JDBC --> MYSQL[(MySQL 8.0)]
```

The desktop adapters in `BackendServices` retain the service-shaped interfaces used by Swing screens while sending migrated operations through `BackendHttpClient`. The backend packages the shared service/DAO/model classes into its WAR. For these migrated workflows, Swing does not call JDBC directly.

## Technology Stack

| Area | Technology |
|---|---|
| Language/runtime | Java 17-compatible source and APIs |
| Desktop UI | Java Swing and AWT |
| Desktop transport | Java `HttpClient`, JSON via Gson |
| Backend | Jakarta Servlet 6.0 on Apache Tomcat 10.1 |
| Database | MySQL 8.0 via JDBC and MySQL Connector/J |
| Persistence pattern | DAO classes and shared service layer |
| Builds | Apache Ant; NetBeans Java-with-Ant structure for desktop |
| API payloads | UTF-8 JSON |

The editor/IDE is not required at runtime. Open the root project in NetBeans as a Java-with-Ant project, or use Ant from a terminal.

## Application Modules

| Module | Location | Purpose |
|---|---|---|
| Desktop client | `src/library/management/system/ui/` | Swing screens, validation, display, and navigation |
| Desktop HTTP client/adapters | `BackendHttpClient.java`, `BackendServices.java` | HTTPS requests, cookies, CSRF token, and compatibility adapters |
| Servlet backend | `backend/src/library/management/backend/` | Servlet endpoints, DTOs, validation, authorization, and filters |
| Shared services | `src/library/management/system/service/` | Authentication, circulation, fines, reservations, reports, and business rules |
| Data access | `src/library/management/system/dao/` | JDBC persistence for each domain area |
| Database support | `src/library/management/system/db/` | External settings, connection creation, and transactions |
| Models and hierarchy | `src/library/management/system/model/`, `item/`, `member/` | Users, issues, fines, reservations, items, and member types |

## Authentication and Security

- Login is handled by `AuthenticationServlet` and the shared `AuthenticationService`. Usernames, passwords, and role values supplied by a client do not establish authorization; the backend stores an immutable principal in the HTTP session and reloads account status/role for authorization checks.
- Login rotates an existing HTTP session. Logout invalidates that session. The desktop HTTP client retains the session cookie and the CSRF token returned by the backend.
- Cookie-authenticated state-changing API requests require the session CSRF token. Login and public registration use the configured request-origin/header checks. The backend does not enable cross-origin access as a shortcut.
- Current password hashes use `PBKDF2WithHmacSHA256`, 600,000 iterations, a random 16-byte salt, and a 256-bit derived key. The service recognizes the legacy salted SHA-256 scheme and upgrades a legacy account after successful authentication.
- API responses use DTOs such as `SafeUser`; password hashes and salts are not sent to the desktop. Server errors are returned through the common JSON envelope without SQL text, credentials, or stack traces.
- Database credentials are read from an external `db.properties` file using the `library.db.config` JVM property. The real file must remain outside source control and distributable artifacts.
- The Servlet descriptor marks session cookies `Secure` and `HttpOnly`; `backend/web/META-INF/context.xml` configures `SameSite=Lax`. TLS itself must be configured in Tomcat with a valid certificate. For local self-signed development certificates, Java must trust the configured certificate and hostname validation must remain enabled.

These are implementation details, not a claim that the whole application has passed a production security audit.

## Database Design

The schema in [library_schema.sql](library_schema.sql) defines six main tables:

| Table | Purpose and relationships |
|---|---|
| `users` | Login/account data, role, status, and password scheme metadata |
| `members` | Member type and profile/approval data; references `users.user_id` |
| `books` | Catalogue and copy inventory |
| `issues` | Borrowing records; references members, books, and issuing/returning users |
| `reservations` | Member/book queue entries and reservation status |
| `fines` | Fine amount, payments, and status; references an issue, member, and optional paying user |

The schema uses primary/foreign keys, unique account and ISBN fields, checks for inventory and fine amounts, and indexes for common lookups. It also contains compatibility SQL for selected column additions. Review the script before applying it to an existing installation.

`library_schema.sql` creates the database and an application account for a fresh setup. Its password is a placeholder that must be replaced before execution. The script currently grants `SELECT`, `INSERT`, `UPDATE`, `DELETE`, and `ALTER` on `library_db`; assess that privilege set for the intended environment. The script seeds an active librarian with a stored password hash but does not include a plaintext demo password. Do not assume a particular demo password from this repository.

## Borrowing Rules and Fine Calculation

Rules are represented by the `MemberType`, `StudentMember`, and `FacultyMember` hierarchy and applied through the service/DAO logic.

| Member type | Maximum active books | Default loan period | Fine per overdue day |
|---|---:|---:|---:|
| Student | 3 | 14 days | ₹5 |
| Faculty | 10 | 30 days | ₹2 |

Other implemented checks include active-member eligibility, a borrowing block when unpaid balances exceed ₹100, reference-book issue restrictions, prevention of duplicate active copies for one member, and non-negative copy availability. A return can create an overdue fine; it does not pay that fine. Fine payments can be partial or full, and the remaining amount is calculated from the unpaid balance.

The librarian issue endpoint accepts an optional positive `loanDays` value; when omitted, the service uses the member type's default period. This API option is librarian-controlled and does not change the member defaults above.

## Reservation Workflow

Reservations are created for books with no available copies and are ordered by reservation time (with reservation ID as a deterministic tie-break in the service ordering helper). When a copy is returned, the persistence workflow reconciles READY holds and promotes the next eligible waiter. It evaluates member status and borrowing conditions, so an ineligible queue entry need not permanently block later eligible entries. The exact hold/fulfillment behavior is implemented in `ReservationDAO`, `IssueDAO`, and `ReservationService`; edge cases should still be exercised against a dedicated integration database before production use.

## API

The API uses JSON responses shaped as `{"success": true, "message": "Request successful", "data": ...}`; errors use the same fields with `success: false`. Authentication is cookie/session based. Mutating requests use the CSRF token associated with that session in `X-CSRF-Token`.

| Method | Path | Access | Description |
|---|---|---|---|
| `GET` | `/api/health` | Public | Backend health; does not check MySQL connectivity |
| `POST` | `/api/auth/login` | Public, request-origin/header check | Authenticate and establish session |
| `POST` | `/api/auth/logout` | Authenticated, CSRF | Invalidate current session |
| `GET` | `/api/me` | Authenticated | Current user/profile and CSRF state |
| `GET` | `/api/books` | Authenticated | Search/list catalogue |
| `GET` | `/api/books/{id}` | Authenticated | Retrieve a catalogue item |
| `POST` | `/api/books` | Librarian, CSRF | Add a book |
| `PUT` | `/api/books/{id}` | Librarian, CSRF | Update a book |
| `DELETE` | `/api/books/{id}` | Librarian, CSRF | Remove a book where allowed |
| `GET` | `/api/members` | Librarian | List members |
| `GET` | `/api/members/{id}` | Member owner or librarian | Read member details |
| `POST` | `/api/members` | Public registration, request-origin/header check | Register a pending member |
| `PUT` | `/api/members/{id}` | Member owner or librarian, CSRF | Update member profile |
| `PATCH` | `/api/members/{id}/status` | Librarian, CSRF | Change member status or reject registration |
| `GET` | `/api/me/issues` | Member | Read own active issues |
| `GET` | `/api/me/history` | Member | Read own borrowing history |
| `GET` | `/api/issues` | Librarian | Read administrative active-issue listing; optional `memberId` narrows the result |
| `POST` | `/api/issues` | Librarian, CSRF | Issue a book; `loanDays` is optional |
| `POST` | `/api/issues/{id}/return` | Librarian, CSRF | Return an issued book |
| `GET` | `/api/me/reservations` | Member | Read own reservations |
| `GET` | `/api/reservations` | Librarian | Read reservations administratively |
| `POST` | `/api/me/reservations` | Member, CSRF | Reserve a book when eligible |
| `DELETE` | `/api/reservations/{id}` | Reservation owner or librarian, CSRF | Cancel a reservation |
| `GET` | `/api/me/fines` | Member | Read own fines |
| `GET` | `/api/fines` | Librarian | Read fines administratively |
| `POST` | `/api/fines/{id}/payments` | Librarian, CSRF | Record a partial or full payment |
| `GET` | `/api/reports/dashboard` | Librarian | Dashboard statistics |
| `GET` | `/api/reports/circulation` | Librarian | Current issue/overdue report; supports `status` and `q` filters |
| `GET` | `/api/reports/fines` | Librarian | Fine report; supports `status` and `q` filters |

See servlet mappings in [web.xml](backend/web/WEB-INF/web.xml) and endpoint implementations in `backend/src/library/management/backend/servlet/` for request DTOs and validation details.

## Requirements

- JDK 17 or newer. The Ant compiler targets Java 17 using `--release 17`.
- Apache Ant.
- MySQL 8.0 for backend runtime.
- Apache Tomcat 10.1 (Servlet API 6.0 compatible).
- MySQL Connector/J at `lib/mysql-connector-j.jar`.
- Gson at `backend/lib/gson-2.11.0.jar`; the desktop distribution includes Gson under `dist/lib/`.
- Jakarta Servlet API 6.0 at `backend/lib/jakarta.servlet-api-6.0.0.jar` for backend compilation. Tomcat provides the Servlet API at runtime; it is not packaged in the WAR.

NetBeans is optional. The root `build.xml`, `manifest.mf`, and `nbproject/` metadata provide the Java-with-Ant project structure.

## Installation and Setup

### A. Database setup

1. Install MySQL 8.0 and create/configure an application account for the backend.
2. Review [library_schema.sql](library_schema.sql). For a fresh local database, replace the SQL user's password placeholder with a unique local secret, then run the script with an account authorized to create the database and grant privileges.
3. For an existing database, inspect the migration statements and current schema before applying anything. The README does not recommend re-running schema changes blindly against existing data.

### B. External database configuration

Create `db.properties` outside Git and outside the JAR/WAR, for example in a protected configuration directory:

```properties
db.url=jdbc:mysql://localhost:3306/library_db?useSSL=false&allowPublicKeyRetrieval=true
db.user=YOUR_DB_USERNAME
db.password=YOUR_PASSWORD
```

Tell the Tomcat JVM where the file is located:

```text
-Dlibrary.db.config=C:\secure\library\db.properties
```

For a Windows Tomcat service, add this JVM option through the service's Java configuration. For a foreground Tomcat instance, configure the option in its startup environment. Keep the real file readable only by the service account. `src/db.properties.example` is a template, not a runtime secret file.

### C. Backend build and Tomcat deployment

From the backend directory:

```powershell
cd D:\Library-Management-System\backend
ant clean
ant compile
ant war
ant test-unit
```

The WAR is `backend/dist/LibraryManagementBackend.war`. Deploy it to the Tomcat 10.1 `webapps` directory; its context path is `/LibraryManagementBackend`.

Configure Tomcat HTTPS in `conf/server.xml` with a certificate and matching private key. The certificate must identify the hostname used by the client. For a self-signed local certificate, configure the desktop Java client to trust that development certificate using `-Dlibrary.backend.trustCertificate=C:\secure\library\localhost-cert.pem` or `LIBRARY_BACKEND_TRUST_CERT`. Trusting a development certificate does not disable hostname verification. Do not distribute a private key with this project.

The client API base URL defaults to:

```text
https://localhost:8443/LibraryManagementBackend/api
```

Override the URL with `-Dlibrary.backend.url=https://host:port/LibraryManagementBackend` or `LIBRARY_BACKEND_URL`. The client appends `/api` when needed. Use HTTPS for deployment; do not weaken the session-cookie or TLS settings to work around trust errors.

### D. Desktop build and run

From the project root:

```powershell
cd D:\Library-Management-System
ant clean
ant compile
ant jar
ant test-unit
```

The executable is `dist/Library-Management-System.jar`; Gson is copied to `dist/lib/gson-2.11.0.jar` and referenced relatively by the manifest. Launch it with:

```powershell
java -jar dist\Library-Management-System.jar
```

For NetBeans, open the repository root as an existing Java-with-Ant project and use Clean and Build/Run. The desktop JAR does not need MySQL Connector/J for migrated UI workflows; Connector/J is packaged with the backend because the shared DAO layer runs there.

## Testing and Verification

### Automated tests freshly run for this README update

| Target | Result |
|---|---|
| Desktop `ant clean` | Failed: Windows could not delete `dist/Library-Management-System.jar` because the file was reported as in use |
| Desktop `ant compile` | Passed |
| Desktop `ant jar` | Passed |
| Desktop `ant test-unit` | Passed: 32 tests |
| Backend `ant clean` | Passed |
| Backend `ant compile` | Passed |
| Backend `ant war` | Passed |
| Backend `ant test-unit` | Passed: 47 tests (36 security/API and 11 business API tests) |

The unit tests use controlled test doubles and in-process HTTP stubs; they do not prove all MySQL-backed workflows. The desktop clean failure is usually caused by an open JAR handle; close the application or any process inspecting the JAR, then rerun `ant clean`.

### Manual/live verification

The project owner reports that the installed Tomcat service and MySQL service were running, `/LibraryManagementBackend/api/health` returned HTTP 200, librarian login succeeded, and the dashboard, books, members, issue/return, reservations, fines/payments, and reports screens were exercised. This is owner-reported manual verification, not a fresh reproduction in this README update. A fresh Java-client reachability attempt during the current work returned `java.net.ConnectException`, so live HTTPS/login behavior should be rechecked on the Windows machine where the Tomcat service is reachable. `GET /api/health` does not test the database connection.

No automated real-MySQL integration suite is included in these Ant unit-test targets. Use a dedicated test database for repeatable record-changing integration tests; do not use production data for destructive testing.

## Project Directory Structure

```text
Library-Management-System/
├── src/                              Desktop/shared Java code and db.properties.example
│   └── library/management/system/    UI, services, DAOs, models, utilities
├── test/                             Dependency-free desktop unit tests
├── backend/
│   ├── src/library/management/backend/  Servlet API, auth, DTO, filter, and service bridge
│   ├── test/                            Backend unit/API tests
│   ├── web/WEB-INF/web.xml              Servlet and filter mappings
│   ├── web/META-INF/context.xml          SameSite cookie configuration
│   ├── lib/                             Servlet API compile dependency and Gson
│   └── build.xml                        Backend Ant WAR build
├── lib/mysql-connector-j.jar             JDBC driver for backend runtime
├── nbproject/                            NetBeans Java-with-Ant metadata
├── library_schema.sql                    MySQL schema/bootstrap script
├── build.xml                             Desktop Ant build
├── manifest.mf                           Desktop executable-JAR manifest
└── README.md
```

`nbproject/` contains the NetBeans Java-with-Ant project configuration and is part of the project; retain it when sharing or packaging the source. Per-user NetBeans settings under `nbproject/private/`, IDE-specific caches/settings such as `.vscode/`, generated `build/` and `dist/` directories, `.local-runtime/`, the real `db.properties`, and generated archives are machine-local or generated content and should generally be excluded from source distributions.

## Troubleshooting

| Problem | Checks |
|---|---|
| Desktop cannot reach backend | Confirm Tomcat is running, the WAR context is `/LibraryManagementBackend`, the client URL is correct, and the selected hostname resolves to an active HTTPS connector. |
| TLS certificate/hostname error | Configure the correct development or trusted server certificate and ensure its SAN matches the URL hostname. Do not disable certificate or hostname verification. |
| Login reports database unavailable | Confirm the Tomcat JVM's `library.db.config` path, database URL/schema, service-account permissions, MySQL availability, and Tomcat logs. Never log credentials or full SQL errors to the client. |
| 401 on an API request | Sign in again; verify that the session cookie is retained and the account is active. |
| 403 on a mutation | Obtain/use the CSRF token returned for the current session and send it in `X-CSRF-Token`; verify the request origin/header check. |
| `ant clean` cannot delete the desktop JAR | Close the running desktop client and any program holding the JAR, then retry. |
| WAR compilation cannot find Servlet/Gson/Connector/J | Verify the required JARs under `backend/lib/` and `lib/` and rerun the backend Ant build. |

## Known Limitations

- The current README update did not reproduce the reported manual workflows; the fresh local health/login probe could not connect to the local listener from this execution environment.
- The health route is intentionally independent of MySQL; a successful health response is not proof of database connectivity.
- The available test targets are dependency-free unit/API tests, not a comprehensive real-MySQL integration suite.
- The desktop `ant clean` command failed in the latest run because the JAR was locked, although compile, packaging, and unit tests succeeded afterward.
- The schema script contains user/privilege and compatibility DDL statements. Review them before applying to an existing database.
- A production deployment still requires operator-managed TLS certificates, external database credentials, least-privilege database configuration, backups, and operational monitoring.

## Future Enhancements

- Add repeatable integration tests against a separately provisioned test database.
- Add automated end-to-end tests for desktop-to-Tomcat session and business flows.
- Add deployment automation and operational health checks that distinguish application health from database health.
- Evaluate database privileges and schema migrations for a production deployment.

## Author and Project Information

Library Management System — Java desktop and Servlet backend academic project. The repository contains the application source, Ant builds, schema, and tests. Contact and institutional details are intentionally omitted from this README.
