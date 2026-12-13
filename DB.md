# Database Integration (Supabase PostgreSQL + Ktor)

MDF uses **Supabase PostgreSQL** as its cloud database, accessed through a separate **Ktor REST API** backend. The Android application does not connect directly to PostgreSQL. Instead, it communicates with the backend API, which handles authentication verification, database operations, and data access.

The application follows an **offline-first architecture**: Android uses Room for local persistence, while the backend provides the foundation for synchronizing account data with the cloud.

## 1. Technology Stack

| Component             | Technology                | Purpose                                                             |
| --------------------- | ------------------------- | ------------------------------------------------------------------- |
| Cloud database        | Supabase PostgreSQL       | Stores account-related application data                             |
| Backend API           | Kotlin + Ktor             | Handles client requests and database operations                     |
| Database connectivity | JDBC + HikariCP           | Manages PostgreSQL connections and connection pooling               |
| Database migrations   | Flyway                    | Maintains and versions database schema changes                      |
| Authentication        | Supabase Auth             | Handles user registration and login                                 |
| Token verification    | JWT + JWKS                | Allows Ktor to verify Supabase-issued access tokens                 |
| Local database        | Android Room              | Provides offline data persistence                                   |
| Configuration         | dotenv + application.conf | Separates local environment settings from application configuration |

### 2. System Architecture

The database integration follows this general request flow:

1. A user registers or logs in through Supabase Auth.
2. Supabase issues an access token (JWT) after successful authentication.
3. The Android application sends requests to the Ktor API with the access token in the HTTP Authorization header.
4. Ktor validates the JWT using Supabase's public signing keys (JWKS).
5. Once authenticated, Ktor identifies the current user and performs the requested database operation.
6. PostgreSQL applies the configured Row Level Security (RLS) policies to restrict access to the appropriate user's records.
7. The API returns the result to the Android application.

**Architecture overview:**

```text
Android Application
       |
       |-- Room (Local Database)
       |
       |-- Supabase Auth
       |       |
       |       |-- Sign Up / Login
       |       |-- Access Token (JWT)
       |
       |-- Ktor REST API
               |
               |-- JWT Verification (JWKS)
               |-- Authentication & Authorization
               |-- Repositories / Services
               |
               |-- HikariCP Connection Pool
                       |
                       |-- Supabase PostgreSQL
                               |
                               |-- Database Tables
                               |-- Foreign Keys
                               |-- Row Level Security (RLS)
                               |-- Flyway Migrations
```

### 3. Supabase PostgreSQL Setup

A Supabase project provides the managed PostgreSQL database used by the backend.

The backend connects to PostgreSQL through the **Supabase Session Pooler**, rather than exposing database credentials to the Android application.

For local development:

1. Create a Supabase project.
2. Obtain the PostgreSQL connection information from the project's database connection settings.
3. Select the Session Pooler connection option.
4. Configure the connection URL, database username, and password in the backend's local environment file.
5. Ensure the backend database role has only the permissions required by the application and does not have `BYPASSRLS`.

The backend uses a dedicated database role (`mdf_api`) for application database access. Database permissions and RLS policies are important because authenticated users must only be able to access their own records.

### 4. Environment Configuration

The backend uses a local `.env` file for development configuration. The file should be located in the backend project root, alongside the Gradle build files.

The following environment variables are used:

```env
# Database connection
DB_JDBC_URL=jdbc:postgresql://YOUR_SESSION_POOLER_HOST:5432/postgres
DB_USERNAME=YOUR_DATABASE_USERNAME
DB_PASSWORD=YOUR_DATABASE_PASSWORD

# Flyway migration connection
FLYWAY_URL=jdbc:postgresql://YOUR_SESSION_POOLER_HOST:5432/postgres
FLYWAY_USER=YOUR_MIGRATION_USERNAME
FLYWAY_PASSWORD=YOUR_MIGRATION_PASSWORD

# Supabase Auth configuration
SUPABASE_URL=https://YOUR_PROJECT_REF.supabase.co
SUPABASE_ANON_KEY=YOUR_SUPABASE_PUBLIC_KEY
SUPABASE_JWT_ISSUER=https://YOUR_PROJECT_REF.supabase.co/auth/v1
SUPABASE_JWKS_URL=https://YOUR_PROJECT_REF.supabase.co/auth/v1/.well-known/jwks.json

# Dedicated integration-test project only (never point these at development)
TEST_DB_JDBC_URL=jdbc:postgresql://TEST_POOLER_HOST:5432/postgres
TEST_DB_USERNAME=TEST_APPLICATION_ROLE
TEST_DB_PASSWORD=TEST_APPLICATION_PASSWORD
TEST_FLYWAY_URL=jdbc:postgresql://TEST_POOLER_HOST:5432/postgres
TEST_FLYWAY_USER=TEST_MIGRATION_ROLE
TEST_FLYWAY_PASSWORD=TEST_MIGRATION_PASSWORD
TEST_USER_A_ID=TEST_USER_A_UUID
TEST_USER_B_ID=TEST_USER_B_UUID
```

Replace the placeholder values with the credentials and URLs from your own Supabase project.

**Security considerations:**

- Never commit `.env` to version control.
- Include `.env.example` with placeholder values to help other developers configure their environments.
- Do not use the Supabase `service_role` key as the application's public key.
- Never expose database passwords, private signing keys, or other backend secrets in the Android application.
- Configure GitHub Actions secrets separately when running database integration tests.

### 5. Database Connection and Connection Pooling

The backend uses **HikariCP** to manage PostgreSQL connections.

A centralized `DatabaseFactory` is responsible for creating and managing the connection pool. This avoids creating a new database connection for every API request.

The connection configuration is loaded from the backend application configuration and environment variables.

The connection pool is initialized when the Ktor application starts and closed when the application shuts down.

### 6. Database Schema Management with Flyway

Database schema changes are managed using Flyway migrations.

Instead of manually creating or modifying database tables through the Supabase SQL Editor, schema changes are maintained as versioned SQL migration files.

Migration files are stored in:

```text
src/main/resources/db/migration/
```

Each migration follows Flyway's naming convention:

```text
V1__initial_schema.sql
V2__additional_schema_changes.sql
```

The migration process provides:

- Version-controlled database schema changes.
- A consistent database structure across development and test environments.
- A migration history that records which changes have already been applied.
- A repeatable process for setting up a new database instance.

To execute the configured migration runner:

```bash
./gradlew runMigrations
```

On Windows:

```powershell
.\gradlew.bat runMigrations
```

For the dedicated integration-test database, use the separate task:

```bash
./gradlew runTestMigrations
```

`runMigrations` reads only `FLYWAY_URL`, `FLYWAY_USER`, and `FLYWAY_PASSWORD`. `runTestMigrations` reads only `TEST_FLYWAY_URL`, `TEST_FLYWAY_USER`, and `TEST_FLYWAY_PASSWORD`. Neither task falls back to the other environment's variables.

Migrations should be reviewed and tested before being applied to a production database. Avoid modifying migrations that have already been applied; create a new migration for subsequent schema changes.

### 7. Authentication and Row Level Security (RLS)

MDF uses **Supabase Auth** for user registration and login. Authentication is handled by Supabase rather than implementing a separate password-management system in Ktor.

The Android application obtains authentication tokens from Supabase and includes the access token when communicating with protected Ktor endpoints.

Ktor verifies the token using Supabase's JWT signing keys (JWKS), extracts the authenticated user's identity, and uses that identity when performing database operations.

For database-level access control, the backend establishes a transaction-local PostgreSQL user context using:

```sql
SET LOCAL app.current_user_id = 'authenticated-user-id';
```

The database's RLS policies use this context to restrict queries and modifications to the authenticated user's records.

This provides an additional security layer beyond application-level authorization.

**Important:** The user context must be established within the same database transaction as the queries that rely on it. This is particularly important when using a connection pool, because database connections are reused between requests.

### 8. Cloud Synchronization

The backend exposes authenticated synchronization endpoints while the Android application remains offline-first:

- `POST /api/v1/sync/push` accepts up to 50 operations and returns one result per operation.
- `GET /api/v1/sync/pull?afterChangeId=0&pageSize=100` returns account-scoped incremental changes. The maximum page size is 500.
- Push results are `APPLIED`, `CONFLICT`, or `REJECTED`.
- `operationId` provides idempotency; `expectedRevision` provides optimistic concurrency.
- UPSERT changes include complete aggregate snapshots. DELETE changes contain a null payload.
- Per-account change IDs are allocated under a row lock in `account_sync_state`.

Existing prescription and purchase CRUD mutations also write synchronization changes in the same database transaction. Deleting a prescription tombstones its active purchase batches and emits a DELETE change for each affected aggregate. Purchase item history is retained; a medicine referenced by purchase history cannot be physically removed.

The synchronization contract does not perform automatic field-level conflict merging. The mobile client remains responsible for applying pulled changes to Room and for explicitly approving import of eligible local records into an authenticated cloud account.

### 9. Integration Testing

The project uses a separate Supabase test project for database integration testing.

This keeps integration-test data separate from development data and avoids requiring Docker or a locally hosted PostgreSQL instance.

The integration-test configuration uses its own environment variables and database credentials. GitHub Actions secrets provide these values when the integration-test workflow is manually triggered.

The project separates:

- **Unit tests:** Test individual application components without depending on a live database.
- **Integration tests:** Verify interactions with the configured PostgreSQL database and related backend components.
- **Manual API tests:** Use the VS Code REST Client extension to test HTTP endpoints, authentication, and account-level access restrictions.

The normal CI workflow runs build and quality checks independently of the manually triggered database integration workflow.

### 10. Setting Up the Database Integration on Another Machine

To reproduce the database integration:

1. Clone the repository.
2. Install the required Java 21 development environment.
3. Create or obtain access to a Supabase project.
4. Configure the PostgreSQL Session Pooler connection.
5. Create the required database role and configure its permissions.
6. Copy `.env.example` to `.env` and provide the appropriate credentials.
7. Run the Flyway migration task.
8. Start the Ktor backend.
9. Verify database connectivity through the health endpoint:

```http
GET http://localhost:8080/health/database
```

1. Test authentication and protected API endpoints using the provided REST Client test file.

Once these steps are completed, the Ktor backend should be able to connect to the Supabase PostgreSQL database and serve authenticated API requests.

---

**Architecture principle:** The Android application is responsible for local data persistence and offline functionality. Supabase Auth manages user identity, Ktor acts as the controlled access layer for cloud data, and PostgreSQL provides persistent cloud storage with database-level access restrictions.
