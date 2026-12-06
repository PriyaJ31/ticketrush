# Design decisions

## Spring Boot 4.1 rather than 3.x
Free security patches for the 3.x line ended in June 2026; 4.1 receives them until July 2027.
Trade-off: many online examples still target 3.x, and several starter and package names changed.

## Flyway owns the schema
Hibernate runs with `ddl-auto: validate`, so schema changes are explicit, versioned SQL and any
mismatch with the entities fails at startup.

## Tables are introduced with their features
Each migration arrives with the code that uses it, instead of guessing the whole schema up front.

## Integration tests use real PostgreSQL and Redis
Locking and constraint behaviour is the core of this project, and in-memory substitutes such as
H2 do not reproduce it faithfully. Trade-off: tests need Docker.

## Only infrastructure runs in Docker during development
The API runs on the host for faster restarts and easier debugging.
