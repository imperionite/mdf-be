# mdfapi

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

| Task                              | Description                         |
| --------------------------------- | ----------------------------------- |
| `./gradlew clean test`            | Run the tests                       |
| `./gradlew cean build`            | Build the project                   |
| `./gradlew run`                   | Run the server                      |
| `.\gradlew.bat runMigrations`     | Applies pending database migrations |
| `.\gradlew.bat ktlintCheck`       | Check formatting                    |
| `.\gradlew.bat ktlintFormat`      | Format codes                        |
| `.\gradlew.bat compileKotlin`     | Type checking prod source codes     |
| `.\gradlew.bat compileTestKotlin` | Type checking test source codes     |
| `.\gradlew.bat --version`         | Gradle version                      |
| `.\gradlew.bat tasks --all`       | Run all tasks                       |
| `.\gradlew.bat integrationTest`   | Run integration test                |

If the server starts successfully, you'll see the following output:

```sh
2024-12-04 14:32:45.584 [main] INFO  Application - Application started in 0.303 seconds.
2024-12-04 14:32:45.682 [main] INFO  Application - Responding at http://0.0.0.0:8080
```
