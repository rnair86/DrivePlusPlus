# Driving School Management Platform 

## Buisness Requirements
This project is a Driving School management platform called Drive Plus Plus and 
it is intended to be used to manage day to day activities of driving school like

- register New students and teachers
- Manage student classes
- Create and manage courses
- create and manage appointments
- create and manage Test scedules
- send out notifications to students and teachers about upcoming classes / tests/ payment reminders
- Create and manage notification preferences for each type of notification event
- Microservice architecture, cheap to run on day one, scalable later without re-architecting.
- Clean Architecture inside each service — core/application have zero framework imports and are unit-testable without framework dependencies.

## Initial High Level System Design
Review the [system design](docs/system-design/driving-school-system-design.md) before proceeding.

## Technical Decisions 
- Microservice architecture, cheap to run on day one, scalable later without re-architecting.
- Kotlin on Quarkus, using virtual threads (@RunOnVirtualThread) instead of the reactive stack : plain blocking JDBC/Hibernate, high concurrency, low memory overhead.
- Clean Architecture inside each service 
- RabbitMQ for all cross-service communication that isn't a direct synchronous read.
- PostgreSQL, for Database
- Flyway for migration
- Helm charts, one per service.
= Gradle for dependency management with shared plugin


## Coding standards

1. Use latest versions of libraries and idiomatic approaches as of today
2. Keep it simple - NEVER over-engineer, ALWAYS simplify, NO unnecessary defensive programming. No extra features - focus on simplicity.
3. Be concise. Keep README minimal. IMPORTANT: no emojis ever
4. When hitting issues, always identify root cause before trying a fix. Do not guess. Prove with evidence, then fix the root cause.
5. Before every commit, run Spotless on each module you changed and do not commit until it passes. From the repo root in PowerShell: `.\gradlew.bat :<service>:spotlessCheck`. If it fails, run `.\gradlew.bat :<service>:spotlessApply`, then `spotlessCheck` again. For root Gradle scripts, run `.\gradlew.bat spotlessCheck`.


## Starting Point 
- The Sharable gradle plugins are already created and  included in the `build-logic` folder 
- `dpp-commons` contains common  code shared by all the services 
- `local` folder contains docker-compose to set up infrastructure to test locally
- For the services there have been some deviation to the project strcture and naming conventions from those mentioned in the design document, so please update the system design document to reflect the changes 


## Issue Tracking
- Follow `work-issue` (`~/.agents/skills/work-issue/SKILL.md`) for every Jira ticket.
- Transition the ticket to `In Progress` as soon as work begins, and to `Done` once its PR is merged.

## Flyway and local service images
Local Gradle and Docker share one PostgreSQL. A service image copies `build/quarkus-app` and does not compile. Flyway refuses to start when that image is behind the database, or when an applied migration file was edited and its checksum changed.

- After adding a migration, build that service and recreate its container before calling local startup done. From the repo root, in PowerShell: `.\gradlew.bat :<service>:quarkusBuild -x test` then `docker compose -f local/docker-compose.services.yml up -d --build --no-deps <service>`.
- Quarkus tests run with `quarkus.flyway.migrate-at-start` against this same database unless the test sets another schema. A test run can apply a new migration before the image has it. Rebuild the image in that same session.
- Do not edit a Flyway file after it has been applied. Put the change in the next version. Update a checksum only for a local database that applied a file you then changed, and only after checking `flyway_schema_history`.

# MANDATORY TASK PLANNING PROTOCOL

Before writing, modifying, or executing any code for a new task, you MUST halt execution and complete the planning phase. 

## 1. Create the Plan File
You must create a new markdown file in the `plans/` directory named `Plan-{Task_Name}.md`, where `{Task_Name}` is a hyphenated, concise summary of the objective.

## 2. Populate the Plan Structure
The file MUST contain the following exact sections:
* **Brief Description:** A concise summary of the requested changes and the overall objective.
* **Implementation Strategy:** A detailed technical explanation of how you will execute the task.
* **Impacted Services:** A comprehensive list of all modules, APIs, databases, or components affected by this change.
* **Architecture Justification:** An explanation of why this specific approach/pattern was chosen over alternatives.
* **Risk Assessment:** Potential edge cases, regressions, security concerns, or bottlenecks to watch out for.
* **Execution Checklist:** A granular, sequential list of subtasks formatted as markdown checkboxes (`- [ ]`).

## 3. Execution & Tracking
* **Strict Halt:** Do not proceed to coding until this document is fully generated.
* **Live Updates:** As you progress through the implementation, you MUST actively update the `Plan-{Task_Name}.md` file to check off (`- [x]`) each subtask.
* **Completion State:** You may only consider the task complete when all items on the Execution Checklist are verified and marked as done.