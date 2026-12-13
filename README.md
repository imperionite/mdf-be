# mdf-be

This project was created using the [Ktor Project Generator](https://start.ktor.io).

Here are some useful links to get you started:

- [Ktor Documentation](https://ktor.io/docs/home.html)
- [Ktor GitHub page](https://github.com/ktorio/ktor)
- [Ktor Slack chat](https://app.slack.com/client/T09229ZC6/C0A974TJ9). [Request an invite](https://surveys.jetbrains.com/s3/kotlin-slack-sign-up)
  .P

## Features

Here's a list of features included in this project:

| Name                                                                                  | Description                                                                        |
| ------------------------------------------------------------------------------------- | ---------------------------------------------------------------------------------- |
| [CORS](https://start.ktor.io/p/io.ktor/server-cors)                                   | Enables Cross-Origin Resource Sharing (CORS)                                       |
| [Status Pages](https://start.ktor.io/p/io.ktor/server-status-pages)                   | Provides exception handling for routes                                             |
| [Call Logging](https://start.ktor.io/p/io.ktor/server-call-logging)                   | Logs client requests                                                               |
| [Content Negotiation](https://start.ktor.io/p/io.ktor/server-content-negotiation)     | Provides automatic content conversion according to Content-Type and Accept headers |
| [kotlinx.serialization](https://start.ktor.io/p/io.ktor/server-kotlinx-serialization) | Handles JSON serialization using kotlinx.serialization library                     |

## Building & Running

To build or run the project, use one of the following tasks:

| Task | Description |
| --- | --- |
| `./gradlew clean test` | Run unit and route tests |
| `./gradlew clean build` | Build and run quality checks |
| `./gradlew run` | Run the server |
| `./gradlew runMigrations` | Apply development database migrations (`FLYWAY_*`) |
| `./gradlew runTestMigrations` | Apply integration-test migrations (`TEST_FLYWAY_*`) |
| `./gradlew integrationTest` | Run PostgreSQL integration tests |
| `./gradlew ktlintCheck` | Check Kotlin formatting |
| `./gradlew ktlintFormat` | Format Kotlin source files |
| `./gradlew compileKotlin` | Compile production source |
| `./gradlew compileTestKotlin` | Compile unit-test source |

If the server starts successfully, you'll see the following output:

```sh
2024-12-04 14:32:45.584 [main] INFO  Application - Application started in 0.303 seconds.
2024-12-04 14:32:45.682 [main] INFO  Application - Responding at http://0.0.0.0:8080
```


## Cloud synchronization API

All synchronization routes require a Supabase access token:

- `POST /api/v1/sync/push` accepts 1–50 independent operations.
- `GET /api/v1/sync/pull?afterChangeId=0&pageSize=100` returns account-scoped incremental changes. Page size is limited to 500.

Push operations use `operationId` for idempotency and `expectedRevision` for optimistic concurrency. UPSERT operations must include a complete prescription or purchase-batch aggregate snapshot. DELETE operations must not include an aggregate payload. Each operation returns `APPLIED`, `CONFLICT`, or `REJECTED` independently.

The Android application remains offline-first. Room remains the local data store; the Ktor API provides authenticated cloud synchronization. Account identity is always derived from the verified JWT, never from a request-supplied owner ID.

See `HTTP/tests.http` for the manual REST Client workflow.
