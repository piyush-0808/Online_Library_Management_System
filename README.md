# Library Management System

A Java Swing/AWT desktop client for library staff and members, backed by a Jakarta Servlet API on Apache Tomcat. The client communicates with the backend over JSON/HTTP; the backend applies the existing service rules and accesses MySQL through JDBC and DAOs.

## Features

- Librarian and member authentication, registration, approval and role-scoped access.
- Book catalogue search and librarian book management.
- Member management, circulation, borrowing history, reservations, fines and reports.
- Student and faculty borrowing limits, loan periods and per-day fine rules.
- FIFO reservation queue with READY holds for the next eligible member.
- PBKDF2 password verification, legacy hash migration, HTTP session cookies and CSRF checks for state-changing API requests.
- Background desktop HTTP operations and backend service/DAO transactions.

## Architecture

```text
Swing/AWT Desktop UI
        |
Java 17 HttpClient (JSON, session cookie, CSRF token)
        | HTTPS
Apache Tomcat 10.1 / Jakarta Servlet 6.0
        |
Service Layer -> DAO Layer -> DBConnection / JDBC
                                |
                             MySQL 8.0
```

The desktop presentation layer uses the HTTP client for user-facing workflows. Business services and JDBC DAOs execute in the Servlet backend. The desktop project retains the shared model and compatibility classes; do not configure the desktop to connect directly to MySQL for migrated workflows.

## Requirements

- Java 17 or newer (the project compiles with `--release 17`).
- Apache Ant and NetBeans Java-with-Ant support for the desktop project.
- Apache Tomcat 10.1 for the backend (Jakarta Servlet 6.0).
- MySQL 8.0 and external database credentials for backend runtime.
- MySQL Connector/J at `lib/mysql-connector-j.jar` for backend build/runtime.
- Gson is supplied under `backend/lib/` and packaged for the desktop HTTP client and backend JSON handling.

The recorded verification environment uses JDK 25.0.2, compiling for Java 17 compatibility. Live Tomcat and MySQL workflows have not been verified in that environment.

## Database configuration

The schema is [library_schema.sql](library_schema.sql). Review it before applying it to a new database. The backend requires an external `db.properties` with:

```properties
db.url=jdbc:mysql://localhost:3306/library_db?useSSL=false&allowPublicKeyRetrieval=true
db.user=YOUR_DB_USERNAME
db.password=REPLACE_WITH_UNIQUE_PASSWORD
```

Use [src/db.properties.example](src/db.properties.example) as the template. Keep the real file outside source control and outside distributable artifacts. Configure Tomcat with a JVM property pointing to the protected file, for example:

```text
-Dlibrary.db.config=C:\secure\library\db.properties
```

`DBConnection` reads this property first. Do not put real credentials in Java source, the WAR, or the submission ZIP.

## Build the desktop client

From the project root:

```text
ant clean
ant compile
ant jar
ant test-unit
```

The executable JAR is `dist/Library-Management-System.jar`; Gson is in `dist/lib/`. Launch it with:

```text
java -jar dist/Library-Management-System.jar
```

The client defaults to `https://localhost:8443/LibraryManagementBackend`. Override it with `-Dlibrary.backend.url=https://host:port/LibraryManagementBackend` or `LIBRARY_BACKEND_URL`. The server certificate must be trusted by the Java runtime. The client reports backend connection failures without requiring database access from the UI.

## Build and deploy the backend

Build from `backend/`:

```text
ant clean
ant compile
ant war
ant test-unit
```

The WAR is `backend/dist/LibraryManagementBackend.war`. Copy it to the Tomcat 10.1 `webapps/` directory or deploy it through Tomcat Manager. The Jakarta Servlet API is container-provided and is not bundled in the WAR. Gson, shared application core classes and Connector/J are included as backend libraries.

Configure an HTTPS connector in Tomcat 10.1 `conf/server.xml` with a valid server certificate and private key before exposing the service. Session cookies are configured Secure and HttpOnly in `web.xml`; `backend/web/META-INF/context.xml` sets SameSite=Lax. These settings do not configure TLS by themselves. Do not disable HTTPS or cookie security to work around certificate problems.

## API overview

All endpoints use JSON envelopes with `success`, `message` and `data` fields. Authentication is held in the HTTP session; the desktop client retains the session cookie and CSRF token. The backend derives the acting user/member from the server-side principal, not request-supplied role or actor IDs.

| Endpoint | Methods | Access |
|---|---|---|
| `/api/health` | GET | Public health check; does not connect to MySQL |
| `/api/auth/login` | POST | Public; establishes session |
| `/api/auth/logout` | POST | Authenticated; invalidates own session |
| `/api/me` | GET | Authenticated current profile |
| `/api/books`, `/api/books/{id}` | GET | Authenticated users |
| `/api/books`, `/api/books/{id}` | POST, PUT, DELETE | Active librarian |
| `/api/members` | GET | Librarian |
| `/api/members` | POST | Public registration; creates a pending member |
| `/api/members/{id}` | GET, PUT | Owner or authorized librarian |
| `/api/members/{id}/status` | PATCH | Librarian |
| `/api/me/issues`, `/api/me/history` | GET | Own member records |
| `/api/issues` | GET, POST | Administrative access per operation; issuing requires librarian |
| `/api/issues/{id}/return` | POST | Librarian |
| `/api/me/reservations` | GET, POST | Own reservations |
| `/api/reservations/{id}` | DELETE | Owner or authorized librarian per operation |
| `/api/me/fines`, `/api/fines` | GET | Own fines or librarian administration |
| `/api/fines/{id}/payments` | POST | Librarian |
| `/api/reports/dashboard`, `/api/reports/circulation`, `/api/reports/fines` | GET | Librarian |

See servlet mappings and authorization code under `backend/src/library/management/backend/` for exact operation behavior.

## Borrowing rules

| Member type | Maximum active books | Loan period | Fine per overdue day |
|---|---:|---:|---:|
| Student | 3 | 14 days | ₹5 |
| Faculty | 10 | 30 days | ₹2 |

Unpaid fines above ₹100 block borrowing. Reference books cannot be issued. A member cannot hold two active issues of the same book; a reservation is placed only when there are no available copies. A return may create a fine but does not pay it.

## Verification status and limitations

Latest recorded local verification ran on 29 November 2026 using JDK 25.0.2 with Java 17 release compatibility:

- Desktop `ant clean`, `ant compile`, `ant jar`, `ant test-unit`: passed; 32/32 unit tests.
- Backend `ant clean`, `ant compile`, `ant war`, `ant test-unit`: passed; 47/47 unit tests.
- Local HTTP stub tests cover session cookies, CSRF handling, role checks and safe unavailable-backend responses.
- The packaged desktop client launched and reported that the backend could not be reached.
- Tomcat was not installed/running. Live HTTPS endpoint, authentication/session, and live MySQL workflows were not verified. No production database records were changed.

The unit tests use controlled test doubles where specified. They are not a substitute for deployment verification against a dedicated test database. Configure Tomcat, TLS and a test database before claiming live integration results.

## Troubleshooting

| Symptom | Check |
|---|---|
| Desktop reports backend unavailable | Confirm Tomcat is running, the WAR context path is `/LibraryManagementBackend`, the configured URL is correct, and HTTPS certificate trust is set up. |
| Login rejected | Check the account is active and approved; confirm backend database configuration and server logs without exposing secrets. |
| Backend cannot load DB settings | Check `-Dlibrary.db.config` points to a readable external file containing all three required properties. |
| WAR fails to start | Confirm Tomcat 10.1, Java 17+, and Jakarta Servlet 6.0 compatibility; inspect Tomcat logs for server-side diagnostics. |
| CSRF rejection | Use the token returned for the current server session on state-changing requests; do not reuse it across independent sessions. |
| `ant` cannot find a library | Confirm `lib/mysql-connector-j.jar`, `backend/lib/gson-2.11.0.jar`, and `backend/lib/jakarta.servlet-api-6.0.0.jar` are present. |

## Project structure

```text
Library-Management-System/
├── src/                         Desktop Java sources and db.properties.example
├── test/                        Dependency-free desktop tests
├── backend/
│   ├── src/                     Servlet, auth, DTO, filter and API code
│   ├── test/                    Backend unit tests
│   ├── web/                     WEB-INF/web.xml and Tomcat context settings
│   ├── lib/                     Servlet API (compile only) and Gson
│   └── build.xml                Backend Ant WAR build
├── nbproject/                   NetBeans Java-with-Ant metadata
├── lib/                         MySQL Connector/J
├── library_schema.sql
├── build.xml                    Desktop Ant build
├── manifest.mf
└── README.md
```
