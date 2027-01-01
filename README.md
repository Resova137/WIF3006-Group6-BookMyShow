# BookMyShow Extended — WIF3006 Component-Based Software Engineering (Group 6)

> **Universiti Malaya (FCSIT) — Semester 1, Session 2026/2027**  
> **Domain:** Entertainment & Media | **Lecturer:** Assoc. Prof. Ts. Dr. Mumtaz Begum Peer Mustafa  
> **Base Repository:** [Ajaykumaryd/bookmyShow](https://github.com/Ajaykumaryd/bookmyShow) (Spring Boot 3.1, Java 17, Maven)

This repository contains Group 6's dual component-model implementation of **BookMyShow Extended** in both **Spring Boot 3.1** (`spring-boot/`) and **Apache Felix OSGi R8** (`osgi/`), together with CASE UML diagrams (`docs/uml/`), automated test suites, runtime verification evidence (`docs/evidence/`), and live demonstration scripts (`docs/demo/`).

---

## 1. Group 6 Module Ownership & Status

| Module | Owner (Matric No.) | GitHub | Branch | 5 Approved Non-CRUD Use Cases | Current Status |
| --- | --- | --- | --- | --- | --- |
| **Module 1** | Abdul Hafiz Bin Abdul Rahim (`22001157`) | `@Hbdvddndl` | `feature/module-1` | Multi-criteria search, verified reviews & weighted rating, recommendations, watchlist alerts, age-rating (`U/P12/16/18`) validation | **Spring Boot implemented & merged to `main` (PR #1, M1.1–M1.5, 22/22 tests)**; **OSGi bundle `module1-discovery` (PR #6, M1.1–M1.5, `m1:` Gogo commands, 25/25 live Felix ITs with Modules 2 and 4)** |
| **Module 2** | Elysia Yung Shi Xi (`23004935`) | `@elysiayunggg` | `feature/module-2` | Showtime conflict & cleaning buffer, interactive seat map blocking, dynamic pricing, cancellation/rescheduling impact, hall utilisation | **Spring Boot (PR #2, M2.1–M2.5, demo page `/module2.html`, 30/30 tests) & OSGi bundle `module2-hall` (PR #5, M2.1–M2.5, `m2:` Gogo commands, 32/32 unit tests + 1/1 live M2+M4 Felix IT) merged to `main`** |
| **Module 3** | Lim Qian Hui (`22091617`) | `@qianhui04` | `feature/module-3` | Pluggable simulated notification dispatcher, sold-out waitlist & auto-alert, box-office analytics, demand/cancellation trends, CSV/PDF export | **Spring Boot implemented & merged to `main` (PR #3, M3.1–M3.5, 24/24 tests)**; **OSGi bundle `module3-notifications` merged to `main` (PR #9, M3.1–M3.5, `m3:` Gogo commands, 70/70 unit tests + 10/10 live Felix integration tests with Modules 2, 4 and 5)** |
| **Module 4** | **Niu Bingkun (`22090512`, Leader)** | `@Resova137` | `main` | **M4.1** Timed seat hold & concurrency guard, **M4.2** Promo engine, **M4.3** Simulated checkout (`CARD/FPX/EWALLET`, optional `pointsToRedeem`) & offline ZXing QR, **M4.4** Tiered refund (`80%/50%/0%` or `100%` cinema-initiated) & seat release, **M4.5** F&B combo bundling (`ShowSeat.isFoodAttached`) | **Implemented & verified on `main` (Spring Boot + OSGi, 21/21 M4/cross-module/live M2 & M5 SB + 8/8 M4 OSGi unit tests + 6/6 M4 Felix IT out of 7/7 FelixContainerIT / 56/56 total, incl. live M3 integration)** |
| **Module 5** | Sanchay A/L Ravindran (`24004588`) | `@SanchayCodes05` | `feature/module-5` | Registration & hashed JWT login, RBAC (`Admin/Cinema Staff/Customer`), loyalty accrual & tier upgrade, points redemption, account deactivation & audit log | **Spring Boot implemented & merged to `main` (PR #4, M5.1–M5.5, 59/59 tests)**; **OSGi bundle `module5-auth-loyalty` merged to `main` (PR #8, M5.1–M5.5, `m5:` Gogo commands, 57/57 unit tests + 14/14 live Felix ITs with Modules 2 and 4)** |

---

## 2. Repository Layout

```text
WIF3006-Group6-BookMyShow/
├── spring-boot/                  # Spring Boot 3.1.12 (Java 17 bytecode, Maven Wrapper 3.9.9, H2 default / optional MySQL)
│   ├── src/main/java/com/example/bookmyshow/
│   │   ├── Controllers/ Models/ Repository/ Services/   # Preserved & bug-fixed upstream BookMyShow (11 endpoints)
│   │   ├── module1/                                     # Complete Module 1 Spring Boot implementation (M1.1–M1.5)
│   │   ├── module2/                                     # Complete Module 2 Spring Boot implementation (M2.1–M2.5)
│   │   ├── module3/                                     # Complete Module 3 Spring Boot implementation (M3.1–M3.5)
│   │   ├── module4/                                     # Complete Module 4 Spring Boot implementation (M4.1–M4.5)
│   │   └── module5/                                     # Complete Module 5 Spring Boot implementation (M5.1–M5.5)
│   └── src/main/resources/static/
│       ├── index.html                                   # Self-contained offline-capable Module 4 demo Web UI
│       └── module2.html                                 # Interactive Module 2 Hall Operations & Pricing demo Web UI
├── osgi/                         # Apache Felix OSGi R8 multi-bundle Maven project (Java 17 bytecode)
│   ├── bookmyshow-api/           # Exported service contracts & DTOs (BSN: com.group6.bms.osgi.api)
│   ├── module1-discovery/        # Module 1 Private-Package DS provider + own H2 tables + ConfigAdmin + m1: Gogo commands (BSN: com.group6.bms.osgi.module1-discovery)
│   ├── module2-hall/             # Module 2 Private-Package DS provider + own H2 tables + ConfigAdmin + m2: Gogo commands (BSN: com.group6.bms.osgi.module2-hall)
│   ├── module3-notifications/    # Module 3 OSGi bundle (M3.1–M3.5, notifications, waitlist, analytics and reporting)
│   ├── module4-booking/          # Private-Package DS provider + H2 JdbcDataSource + ConfigAdmin (BSN: com.group6.bms.osgi.module4-booking)
│   ├── module5-auth-loyalty/     # Module 5 Private-Package DS provider + file-based H2 (survives restarts) + m5: Gogo commands (BSN: com.group6.bms.osgi.module5-auth-loyalty)
│   ├── demo-cli/                 # Dynamic @Reference Gogo shell commands scope "bms" (BSN: com.group6.bms.osgi.demo-cli)
│   └── osgi-runtime/             # Apache Felix 7.0.5 runtime, launch scripts, FelixContainerIT, Module1DiscoveryIT, Module3NotificationAnalyticsIT & Module5AuthLoyaltyIT
├── docs/
│   ├── uml/                      # Draw.io sources & PNGs (Figures 5.1–5.3, Module2_* diagrams & component mapping)
│   ├── evidence/                 # Verified live screenshots & unedited Felix console transcripts (M4 & M2)
│   ├── report/                   # Report code screenshots (docs/report/figures/)
│   ├── demo/                     # Part 2 live demonstration runbooks (M4 & M2)
│   └── module5/                  # Module 5 report sections draft & OSGi guide
└── CONTRIBUTING.md               # Step-by-step teammate onboarding, branching & report budget guide
```

---

## 3. Quick Start (Zero External Database Setup Required)

Prerequisites: **JDK 17 or JDK 21** (Maven Wrapper `.\mvnw.cmd` / `./mvnw` downloads Maven 3.9.9 automatically).

### A. Spring Boot 3.1 Implementation

```powershell
cd spring-boot

# Run full automated test suite (162/162 tests: 6 upstream/context + 22 M1 + 30 M2 + 24 M3 + 21 M4/cross-module/live M2 & M5 + 59 M5; 0 skipped)
.\mvnw.cmd clean test

# Optional for live demos: bootstrap the first Module 5 ADMIN account via env vars
# (needed to exercise M5 admin/RBAC/audit endpoints and promote CINEMA_STAFF accounts for M1/M2 staff actions)
$env:BMS_ADMIN_EMAIL = "admin@bookmyshow.local"
$env:BMS_ADMIN_PASSWORD = "AdminPass123"
# Optional: supply a >=32-byte secret so issued JWTs stay valid across restarts
$env:BMS_JWT_SECRET = "change-me-demo-jwt-secret-at-least-32-bytes"

# Start application on http://localhost:8080 (embedded H2 in MySQL compatibility mode)
.\mvnw.cmd spring-boot:run
```

- **Module 4 Live Demo Web UI:** `http://localhost:8080/`
- **Module 2 Hall Operations Demo Web UI:** `http://localhost:8080/module2.html`
- **Swagger OpenAPI UI:** `http://localhost:8080/swagger-ui/index.html`
- **H2 Web Console:** `http://localhost:8080/h2-console` (JDBC URL: `jdbc:h2:mem:bmsdb`, user: `sa`, blank password)
- **Optional MySQL profile:** `.\mvnw.cmd spring-boot:run -Dspring-boot.run.profiles=mysql`

### B. Apache Felix OSGi R8 Implementation

```powershell
cd osgi

# Build all OSGi bundles and run 167/167 unit tests
# (32 Module 2 + 70 Module 3 + 8 Module 4 + 57 Module 5).
# Stage Felix distribution (17/17 bundles ACTIVE).
# Run 56/56 Felix integration tests
# (7 FelixContainerIT + 25 Module1DiscoveryIT + 10 Module3NotificationAnalyticsIT + 14 Module5AuthLoyaltyIT).
.\mvnw.cmd clean verify

# Optional: first Module 5 ADMIN account and a JWT secret (>=32 bytes), same variables as Spring Boot
$env:BMS_ADMIN_EMAIL = "admin@bookmyshow.local"
$env:BMS_ADMIN_PASSWORD = "AdminPass123"
$env:BMS_JWT_SECRET = "change-me-demo-jwt-secret-at-least-32-bytes"

# Launch interactive Apache Felix Gogo shell
.\osgi-runtime\run-felix.ps1

# macOS / Linux equivalent
./mvnw clean verify
./osgi-runtime/run-felix.sh
```

Inside the `g!` Apache Felix prompt:
```text
lb                        # List all active bundles
bms:status                # Verify dynamic binding and active policy
bms:shows                 # View seeded shows (+48h / +6h / +1h) and seat states
bms:demo                  # Execute complete M4.1–M4.5 flow in OSGi
bms:reconfig 45 90 60     # Live ConfigAdmin hot-reconfiguration without restart
bms:status                # Confirm holdTtlSeconds=45 and 90%/60% tiers applied
stop <module4-id>         # Dynamic hot-unplug of Module 4 bundle
bms:status                # Confirm graceful [DEGRADED] response
start <module4-id>        # Dynamic hot-recovery
bms:status                # Confirm [ONLINE] rebinding
m2:help                   # Module 2 commands (Elysia): m2:status, m2:seatmap 1, m2:block 1 1A MAINTENANCE,
                          #   m2:price 2 2A, m2:occupancy 1, m2:reconfig weekendSurchargePercent 30, m2:cancel 1 "Projector failure"
m1:help                   # Module 1 commands (Abdul Hafiz): m1:status, m1:search scifiction english 8 now_showing,
                          #   m1:recommend 1, m1:watch 1 11, m1:clock 6, m1:alerts, m1:review 1 2 10 "Great", m1:setage <userId> 11, m1:age <userId> 5
                          #   New customers have no age until m1:setage saves one, after m5:register. Ages are kept in Module 5's data folder (bms-data), so they survive restarts
                          #   With Module 5 running, m1:alerts needs a staff user id: m1:alerts <staffUserId>
m5:help                   # Module 5 commands (Sanchay): m5:register "Aina" aina@demo.local, m5:login aina@demo.local (both ask for a hidden password), m5:balance, m5:history
                          #   With Module 5 running, Module 2 staff commands need a staff user id: m2:block 1 1A MAINTENANCE <staffUserId>

# Module 3 — Notifications, Analytics & Reporting
m3:help
m3:status
m3:notify 900001 1 EMAIL GENERAL "Demo notification"
m3:waitlist 2 1
m3:release 900001 1 1
m3:analytics 900001
m3:analytics 900001 ALL ALL 1 1
m3:trends 900001
m3:export 900001 csv
m3:export 900001 pdf

stop 0                    # Clean shutdown
```
Module 3 staff-only commands require an active CINEMA_STAFF or ADMIN account through Module 5. The administrator ID 900001 is used as an example and must correspond to an existing administrator account. Waitlist enrolment requires a sold-out show. CSV and PDF reports are generated in `osgi/m3-reports/` when launched from the `osgi/` directory.
---

## 4. Cross-Module Integration Contracts & Design Boundaries

Both `spring-boot/` and `osgi/bookmyshow-api/` expose shared pure Java service contracts for Modules 1–5. All five Spring Boot modules and all five OSGi bundles are merged to `main`.

- **Module 1 (`MovieDiscoveryService`):** `checkAgeEligibility(int userId, int movieId)` returning `{eligible, reason}` (with backwards-compatible `default boolean isAgeEligible(...)`).
- **Module 2 (`HallOperationsService`):** `isSeatBlocked(int showId, String seatNo)` for maintenance/VIP hold checks (Gap 7) and `List<String> detectAffectedBookings(int showId)` returning booking reference strings (Gap 3).
- **Module 3 (`NotificationAnalyticsService`):** `joinWaitlist(int userId, int showId)` (Gap 5) alongside `notifyWaitlistOnSeatRelease(int showId, int releasedSeatCount)`.
- **Module 4 (`BookingLifecycleService`):** Optional `pointsToRedeem` on checkout (default `0`, backwards-compatible overloads retained), optional `cinemaInitiated` flag on cancellation (default `false` for `80%/50%/0%` tiers; `true` grants a `100%` full refund for cinema-cancelled shows, Gap 4), and optional `default boolean updateShowDateTime(int showId, LocalDateTime newStartTime)` (OSGi-only) hook for Module 2 reschedule sync since Spring Boot shares the JPA `Show` table directly (with `ShowInfo.movieId`/`theaterId`, `CheckoutReceipt.createdAt`/`cancelledAt`, and `CancelReceipt.cancelledAt` exposed via backwards-compatible OSGi DTO constructors).
- **Optional Wiring & Failure Isolation:** Module 4 binds Modules 1, 2, 3 and 5 optionally (`ObjectProvider<...>` in Spring Boot; `@Reference(OPTIONAL, DYNAMIC, GREEDY)` on `volatile` fields in OSGi) so Module 4 works standalone without circular dependencies. Points redemption runs strictly after payment validation passes and rejects over-sized redemptions (`400 LOYALTY_DISCOUNT_EXCEEDS_PAYABLE`) so Spring atomically rolls back Module 5's joined redemption transaction and preserves the active seat hold without wasting points, while loyalty points accrual (`M5.accrueLoyaltyPoints`) and waitlist alerts (`M3.notifyWaitlistOnSeatRelease`) run post-commit in isolated transactions so downstream failures never roll back saved bookings or cancellations.
- **Failed Checkout After Redemption (OSGi only):** OSGi bundles have separate databases, so Module 4 cannot roll back a Module 5 deduction. If a checkout fails after points were taken, Module 4 asks Module 5 to give them back through the OSGi-only interface `CheckoutRedemptionService`. Each checkout attempt has its own reference, and Module 5 keeps the points pending until Module 4 confirms or reverses that reference. If a bundle or the process stops in between, Module 5 settles the leftovers against Module 4's bookings at the next start. `AuthLoyaltyService` itself is unchanged and identical in both frameworks.
- **Gap 6 Design Boundary (No Loyalty Points Reversal on Cancellation):** By explicit group agreement, loyalty points previously accrued on a confirmed booking are **not** reversed or clawed back when a booking is subsequently cancelled; `AuthLoyaltyService` intentionally omits a points-reversal method.

---

## 5. Simulated External Gateways Notice

All external payment channels (`CARD`, `FPX`, `EWALLET`) and notification hooks run in `[SIMULATED / SANDBOX]` mode per course assessment guidelines. Any payment reference ending in `0000` or containing `DECLINE` deterministically triggers a simulated gateway rejection while keeping the customer's seat hold active for retry (and without redeeming loyalty points).
