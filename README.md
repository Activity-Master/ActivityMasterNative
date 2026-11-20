# ActivityMaster Native Image

This smoke test starts Hibernate Reactive and exercises two production
PostgreSQL query paths:

- ActivityMaster Core's enterprise key store inserts and loads a dummy key.
- Geography's place search finds Cape Town through the country hierarchy. It
  excludes an inactive place and an unlinked place with the same prefix.

The smoke test creates minimal fixture schemas inside transactions and rolls
them back. It uses a dedicated empty PostgreSQL database and a user with
permission to create schemas and tables. Use an empty database because the
service queries reference fixed schema names.

## Build and run

Use Maven 4, JDK 25, and GraalVM Native Image 25 with a C toolchain. The build
uses the locally installed ActivityMaster Core, ActivityMaster Client, Geography
Master, and EntityAssist Reactive snapshots. From the DevelopmentSuite root:

```sh
mvn -f ActivityMaster/native-image/pom.xml -Pnative package
```

If GraalVM Native Image is outside your `PATH`, pass
`-Dnative.image.executable=/path/to/graalvm/bin/native-image` to Maven.

Set `AM_POSTGRES_PASSWORD` in the environment, then run:

```sh
AM_POSTGRES_URL=postgresql://127.0.0.1:5432/smoke \
AM_POSTGRES_USER=postgres \
ActivityMaster/native-image/target/activitymaster
```

Success prints `ActivityMaster Core and Geography PostgreSQL queries passed`.
The executable covers the two service query paths with programmatic Hibernate
Reactive bootstrap and a minimal fixture schema.
