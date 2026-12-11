# Contributing Guide — WIF3006 Group 6 (BookMyShow Extended)

This guide explains how each Group 6 member plugs their module into both the **Spring Boot** and **Apache Felix OSGi R8** codebases cleanly, without merge conflicts or report formatting drift.

---

## 1. Branching & Pull Request Workflow

1. Pull the latest `main` branch before starting:
   ```powershell
   git checkout main
   git pull origin main
   ```
2. Create and work exclusively on your assigned module branch:
   - Module 1 (Abdul Hafiz): `git checkout -b feature/module-1`
   - Module 2 (Elysia Yung): `git checkout -b feature/module-2`
   - Module 3 (Lim Qian Hui): `git checkout -b feature/module-3`
   - Module 5 (Sanchay): `git checkout -b feature/module-5`
3. Keep commits small and scoped to your module package/bundle. Do not commit `target/`, `felix-cache/`, `.idea/`, or database credentials.
4. Before opening a Pull Request into `main`, verify both test suites pass locally:
   ```powershell
   cd spring-boot; .\mvnw.cmd test
   cd ..\osgi; .\mvnw.cmd verify
   ```

---

## 2. Extending the Spring Boot Project (`spring-boot/`)

Pure Java service contracts are already reserved for each module under `com.example.bookmyshow.moduleX.api` (zero empty stub beans exist, keeping Swagger UI clean):

- **Module 1:** `com.example.bookmyshow.module1.api.MovieDiscoveryService`
- **Module 2:** `com.example.bookmyshow.module2.api.HallOperationsService`
- **Module 3:** `com.example.bookmyshow.module3.api.NotificationAnalyticsService`
- **Module 5:** `com.example.bookmyshow.module5.api.AuthLoyaltyService`

Follow the exact structure demonstrated in `com.example.bookmyshow.module4`:
1. Create subpackages under `com.example.bookmyshow.moduleX`: `model`, `repository`, `dto`, `service`, `controller`, `exception`.
2. Implement your `moduleX.api.*Service` interface in a Spring `@Service` using constructor injection.
3. Expose REST endpoints under `/api/v1/moduleX/...` with OpenAPI `@Tag` / `@Operation` annotations.
4. Keep external payment/email/SMS adapters strictly `[SIMULATED / SANDBOX]`.
5. Add unit and MockMvc integration tests under `spring-boot/src/test/java/com/example/bookmyshow/moduleX/`.
6. Optionally add a dedicated tab or static HTML page under `src/main/resources/static/` for your Part 2 live demo.

---

## 3. Extending the Apache Felix OSGi R8 Project (`osgi/`)

Shared OSGi service contracts are already exported by `bookmyshow-api` (`com.group6.bms.api.module1` through `module5`, version `1.0.0`).

Follow the exact blueprint in `osgi/module4-booking`:
1. Create a new sibling Maven module directory `osgi/moduleX-<name>/` with `<packaging>bundle</packaging>` and register it in `osgi/pom.xml` `<modules>`.
2. Configure `maven-bundle-plugin:5.1.9` with strict OSGi encapsulation:
   - `<Export-Package>!* </Export-Package>` (hide all implementation classes)
   - `<Private-Package>com.group6.bms.moduleX.internal.*</Private-Package>`
   - `<Import-Package>com.group6.bms.api.moduleX;version="[1.0,2)",org.h2.jdbcx,javax.sql,java.sql,*</Import-Package>`
   - **Important:** Always connect to embedded H2 via `new org.h2.jdbcx.JdbcDataSource()` (never `DriverManager.getConnection(...)`, which fails under OSGi isolated classloaders).
3. Annotate your implementation with OSGi Declarative Services `@Component(service = YourService.class, immediate = true)`.
4. Add your bundle as a staged artifact in `osgi/osgi-runtime/pom.xml` (`copy-osgi-bundles`) and bind it optionally in `demo-cli` using `@Reference(cardinality = OPTIONAL, policy = DYNAMIC, policyOption = GREEDY)` on a `volatile` field.
5. Note on JDK 21: Never remove `<maven.compiler.release>17</maven.compiler.release>` in `osgi/pom.xml`; `maven-bundle-plugin:5.1.9` embeds `bndlib 6.3.1` which requires Java 17 bytecode.
6. Run `.\mvnw.cmd verify` inside `osgi/` and confirm every bundle in `FelixContainerIT` reaches `Bundle.ACTIVE`.

---

## 4. Shared Google Doc Report Guidelines (`Final Report` Tab)

- **Hard Report Limit:** **30 pages maximum, double-spaced**, A4, 1-inch margins, pure black (`#000000`) Times New Roman, unshaded white tables (`#FFFFFF`).
- **Per-Member Page Budget:** To keep the combined 5-member report safely under 30 pages, please keep your total contribution across Sections `5.1`, `7.X` and `8.X` to **`1.75–2.0` pages**:
  - **Section `5.1`:** Add one compact 4-column summary table covering your 5 use cases (`UC ID | Use Case Name | Main Flow Summary | Key Rules and Exceptions`), matching `Table 5.2` (Module 4).
  - **Section `7.X`:** Keep concise Spring Boot and OSGi implementation notes plus **at most 2 landscape screenshots** (1 Spring Boot + 1 OSGi), numbered per section as **`Figure 7.X.1`** and **`Figure 7.X.2`** so figure numbers never collide across teammates.
  - **Section `8.X`:** Fill in your dedicated `Table 8.X` with real executed test inputs, expected outcomes, actual results and `Pass / Pass` in the `SB / OSGi` column.
- **Writing Rules:** Use British English (`analysed`, `behaviour`, `utilisation`, `theatre`), no Oxford comma, no coloured boxes/shaded cells, and never fabricate screenshots or test results.
