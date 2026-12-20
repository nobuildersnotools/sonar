# Repository Guidelines

## Project Structure & Module Organization

Sonar is a multi-module Gradle project. Keep public interfaces in `api/`, shared verification and protocol logic in `common/`, and CAPTCHA generation in `captcha/`. Put platform-specific changes in `bukkit/`, `paper/`, `bungeecord/`, or `velocity/`.

Each module uses `src/main/java/` for Java sources and `src/main/resources/` for resources. Look under `common/src/main/resources/assets/` for protocol codecs, localized configuration, and messages. CAPTCHA fonts live in `captcha/src/main/resources/assets/fonts/`.

## Build & Local Development

Use JDK 21 and the Gradle wrapper to match CI. Java compilation targets release 17.

- `./gradlew build-sonar` cleans all modules, applies Spotless formatting, and builds shaded JARs. Review formatting changes before committing.
- `./gradlew :velocity:shadowJar` builds the Velocity plugin for local testing. Copy `velocity/build/libs/Sonar-Velocity.jar` into your local Velocity proxy’s `plugins/` directory and restart the proxy.
- `./gradlew spotlessCheck` checks formatting without editing files. Run `./gradlew spotlessApply` to apply fixes.

## Coding Style & Naming Conventions

Follow `.editorconfig`. Use UTF-8, two-space indentation, and a final newline in Java files. Spotless removes unused imports and trailing whitespace. Use PascalCase for classes, camelCase for methods and variables, and descriptive names such as `StandardCaptchaGenerator`. Follow nearby code’s use of `final` for parameters and locals.

## Testing Guidelines

Run `./gradlew test` separately from `build-sonar`. The repository has no configured unit test framework, test naming convention, or coverage threshold. For CAPTCHA changes, run `captcha/src/test/java/Main.java` from your IDE and inspect `0.png` in the working directory. Verify behavior on the affected server or proxy before committing.

## Commits & Pull Requests

Fork the repository and create a branch. Use semantic commit messages such as `fix(config): set default max brand length to 128`. Give each PR a descriptive title, explain the changes, link related issues or PRs, and summarize testing.
