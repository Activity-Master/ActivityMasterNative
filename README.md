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
mvn -f ActivityMaster/native-image/pom.xml -Pnative clean package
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
Before opening the database, the executable reads its packaged ActivityMaster persistence
unit with the Guiced streaming parser and checks its transaction entity mapping.
The executable covers the two service query paths with programmatic Hibernate
Reactive bootstrap and a minimal fixture schema.

## Publish and run the snapshot

From a host configured for [guiced.net publishing](https://maven.guiced.net/), run
the following from the DevelopmentSuite root.

```sh
mvn-guicednet -f ActivityMaster/native-image/pom.xml -Pnative clean
```

The native profile attaches a platform-specific JAR to
`com.activity-master:activity-master-native-image:3.0.0-SNAPSHOT`. For example,
the Linux x86-64 build uses classifier `native-linux-x86_64`. Extract the JAR
and keep the companion libraries beside the executable. Run it with the same
`AM_POSTGRES_*` environment variables as the local build.

```sh
unzip "$NATIVE_JAR" 'bin/*'
./bin/activitymaster
```

The same launch also loads the bundled South African PNG through CountryFlagCatalog,
checks the missing country code and renders the robots rules and sitemap for a
local catalog using SEO Master. For these packaged resource and rendering checks
alone, run `./bin/activitymaster --publishing` from the extracted classifier.

The full database smoke also round-trips the Activity Master Client arrangement
pivot request and response, and checks the dimensions and colour of a PNG
resized by Image Master. To verify Mail Master separately against disposable
SMTP, run the following with Docker and Python 3:

```sh
python3 verification/smtp.py ./target/activitymaster
```

The fixture checks the envelope, subject and body received by Mailpit and
removes the container and volume after the check. Pass the extracted
`./bin/activitymaster` to check the packaged executable.

### Database-backed product checks

From the DevelopmentSuite checkout with its pinned dependencies installed in the
local Maven repository, run the owner integration test on the JVM and in a
standalone native executable. The test starts a disposable PostgreSQL container
and uses the product service to perform and verify the operation. Docker,
Maven 4, Python 3.11+ and a GraalVM JDK 25 installation are required.

```sh
python3 ActivityMaster/native-image/verification/products/run.py translations \
  --suite . --repository "$HOME/.m2/repository" --jdk "$GRAALVM_HOME" \
  --output target/product-verification
```

Use `--help` for the product names and the optional Maven toolchains file.
On a rootless Docker host that publishes test ports on IPv4 loopback, set
`TESTCONTAINERS_HOST_OVERRIDE=127.0.0.1` to use IPv4 for the native fixture connections.
Each run creates a fresh directory with the tracing metadata, Linux executable
and a JSON receipt containing its SHA-256 and fully qualified test method.

### Serial port lifecycle

On Linux the serial check connects Cerial Master to a disposable pseudo-terminal
and sends one timed client request. The peer acknowledges the bytes, and the
consumer checks the reply, attempt count, terminal state and port closure. Run
the following from the DevelopmentSuite checkout with the pinned Cerial,
Activity Master and Guiced native-image dependencies installed.

```sh
python3 ActivityMaster/native-image/verification/serial/run.py \
  --suite . --repository "$HOME/.m2/repository" --jdk "$GRAALVM_HOME" \
  --output target/product-verification
```

The JVM and native launches each start with an empty, loopback-only PostgreSQL
container. The verifier waits for application startup, confirms the database
schema was installed, and removes each container and its volume.

### Service coverage on Linux x86-64

The packaged executable, serial verifier and per-product tests have different
entry points. The per-product tests launch the named modules and their owner
fixtures in separate processes so each can install its own database schema.
The table identifies the product entry points exercised by each verifier. The
module descriptors in the pinned suite contain the complete provider lists.

| Suite component | Registration or role | Verification |
| --- | --- | --- |
| parent, bom | Maven parent and dependency management | Build the consuming Client, Core and Geography artifacts using the pinned Maven model. |
| core | ActivityMasterDBModule, ResourceItemBinder | Packaged application parses the persistence descriptor and queries PostgreSQL through EntityAssist. The serial verifier also checks schema installation into an empty database. |
| client | ActivityMasterClientDiscovery and shared DTOs | Packaged application round-trips the arrangement pivot request and response. |
| geography | GeographyBinder | Packaged application executes the geography query in PostgreSQL. |
| geography-country-flags | CountryFlagProvider | Packaged application loads the ZA image and checks a missing country code. |
| seo | SeoModule | Packaged application renders robots rules and a sitemap. |
| images | ImageServiceBinder | Packaged application resizes a PNG and checks decoded dimensions and pixels. |
| mail | MailMasterBinder | SMTP verifier checks the envelope and message received at Mailpit. |
| cerial, cerial-client | CerialMasterModule and the client request/response API | Serial verifier sends and acknowledges a timed request across a pseudo-terminal and checks port closure. |
| translations | TranslationMasterModule and TranslationMasterInstall | Product test stores and reads an exact locale, checks a related locale miss, then updates and deletes the translation. |
| conversations | ConversationModule | Product test verifies stored messages and membership access. |
| documents | DocumentModule | Product test verifies stored payload bytes, categories and labels. |
| forums | ForumModule | Product test verifies subscriber changes and post visibility. |
| notifications | NotificationModule | Product test verifies recipient and nonrecipient views. |
| marketplace-master | MarketplaceModule | Product test verifies the reviewed listing, pending order and grants. |
| wallet | WalletModule | Product test verifies atomic deposits, transfers, withdrawals and retries. |
| payments | PaymentModule | Product test verifies payment state, wallet changes and duplicate confirmation. |
| profiles | ProfileServiceBinder | Product test saves and reads a comprehensive profile. |
| user-sessions | SessionMasterBinder and SessionMasterInstall | Product test creates and resolves a visitor session, expires it and reads back the committed expiry. |

The compatibility matrix excludes RealtorMaster, Task Master, ToDoMaster and
FileMaster. The website is a separate downstream consumer.

The encryption-key smoke uses a stateless transaction with rollback, matching
the Core key-store contract. Maven verify passed on JDK 25. Native image
compilation and execution are separate checks.
