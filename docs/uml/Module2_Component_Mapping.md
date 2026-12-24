# Module 2 Design — Elysia Yung Shi Xi (23004935)

Module 2: Hall Operations, Smart Scheduling & Dynamic Pricing (Spring Boot). Diagrams follow the WIF3006 lecture-note formats:

| File | Lecture-note format followed |
|---|---|
| `Module2_Spring_Component_Architecture.png` / `.drawio` (Figure M2.1) | *Componentizing* notes, Fig. 4.2 / 4.3: UML components with package boxes listing their classes, ball-and-socket provided/required interfaces, dotted "depends on" arrows to a shared base library |
| `Module2_Spring_Container_View.png` / `.drawio` (Figure M2.2) | *Spring Component Model* notes, p.24: `<<Execution Environment>> Spring Container` node holding the Spring beans (class boxes with methods), clients outside with dashed dependency arrows |

The `.drawio` files open in draw.io / diagrams.net and can be edited.

## Table M2.1: Mapping Module 2 objects in multiple layers to components

(Same format as the POS application table in *Week 4 Componentizing POS*.)

| Component | Objects | Layer |
|---|---|---|
| Module 2 Demo Web UI | `static/module2.html` | Presentation (client) |
| Module 2 REST API | `HallOperationsController`, `Module2ExceptionHandler`, request/response DTOs (`ScheduleShowRequest`, `SeatBlockRequest`, `ShowCancelRequest`, `ShowRescheduleRequest`, `ScheduleCheckResponse`, `ScheduledShowResponse`, `SeatMapResponse`, `SeatBlockResponse`, `PriceQuoteResponse`, `ShowChangeResponse`, `OccupancyResponse`, `HallUtilisationResponse`) | Presentation |
| Hall Operations Service (provides `HallOperationsService`) | `HallOperationsServiceImpl`, `HallOperationsProperties`, `HallOperationsException`, enums `BlockReason`, `SeatState`, `ShowChangeType` | Business |
| Hall Operations Data | `SeatBlock`, `ShowChangeLog` (entities); `HallShowRepository`, `SeatBlockRepository`, `ShowChangeLogRepository`, `AffectedBookingRepository` (read-only view of Module 4 bookings) | Data |
| Demo data loader | `Module2DataInitializer` | Business & Data (start-up) |

## Table M2.2: Interfaces provided and required by Module 2

| Interface | Direction | Partner | Methods used | Behaviour when the partner is missing |
|---|---|---|---|---|
| `HallOperationsService` | Provided | Module 4 (Booking) | `isSeatBlocked()` before every seat hold; `calculateDynamicPrice()` for every held seat | n/a (Module 2 is the provider) |
| Module 2 REST API `/api/v1/module2/*` | Provided | Demo Web UI, Swagger | 15 endpoints (M2.1–M2.5 + overview) | n/a |
| `BookingLifecycleService` | Required (optional) | Module 4 (Booking) | `cancelBooking(ref, cinemaInitiated = true)` for 100% refunds when a show is cancelled | Show is still cancelled; each booking is reported as "refund not issued" |
| `NotificationAnalyticsService` | Required (optional) | Module 3 (Notifications) | `dispatchSimulatedNotification()` to alert customers of a cancelled or moved show | Alert skipped and logged; counted as `notificationsSkipped` |
| `AuthLoyaltyService` | Required (optional) | Module 5 (Auth & Loyalty) | `hasRole(userId, "CINEMA_STAFF" / "ADMIN")` before staff-only actions | Role not checked; logged |

Optional interfaces are injected with Spring's `ObjectProvider<…>`, so Module 2 starts and works even when Modules 3 and 5 are not deployed yet.

---

# Module 2 OSGi design (Apache Felix)

| File | Lecture-note format followed |
|---|---|
| `Module2_OSGi_Bundle_Architecture.png` / `.drawio` (Figure M2.3) | *OSGi Component Model* notes: bundles shown as UML components inside the `<<Execution Environment>>` Felix framework, services in the Service Registry as ball-and-socket interfaces, Import-Package as dotted dependencies |
| `Module2_OSGi_Services_and_Bundle_Structure.png` / `.drawio` (Figure M2.4) | *OSGi Component Model* notes p.15 (`<<interface>>` ← implementation with dashed realization, client → interface with solid "uses") and the bundle structure trees (pp.18, 22, 30) |

## Table M2.3: Mapping Module 2 OSGi objects to bundles and layers

| Bundle (component) | Objects | Layer | Visible to other bundles? |
|---|---|---|---|
| `bookmyshow-api` (shared, owned by the group) | `HallOperationsService` (Module 2 contract), `BookingLifecycleService`, `BookingModels` DTOs | Contract / API | Yes: exported packages, version 1.0.0 |
| `module2-hall` (Module 2) | `HallOperationsCommands` (Gogo `m2:` commands) | Presentation (shell) | No: private package; only its Gogo command service is registered |
| `module2-hall` (Module 2) | `HallOperationsServiceImpl` (DS component), `HallAdminOperations` (internal interface), `BlockReason`, records `Hall`, `ScheduledShow`, `SeatView` | Business | Only through the `HallOperationsService` service in the Service Registry |
| `module2-hall` (Module 2) | Own embedded H2 tables `m2_halls`, `m2_schedule`, `m2_seat_blocks`, `m2_show_changes` (via `org.h2.jdbcx.JdbcDataSource`) | Data | No |
| Platform bundles | Felix SCR (Declarative Services), Felix ConfigAdmin, H2 engine, Gogo shell | Runtime | Provide services / packages used by Module 2 |

## Table M2.4: Spring Boot vs OSGi version of Module 2

| Concern | Spring Boot | OSGi (Apache Felix) |
|---|---|---|
| Component definition | `@Service` class in the Spring container | `@Component` (Declarative Services) inside the `module2-hall` bundle |
| How other modules find Module 2 | Spring injects the `HallOperationsService` bean | Module 4 gets `HallOperationsService` from the OSGi Service Registry (`@Reference`) |
| Optional modules (3, 4, 5) | `ObjectProvider<…>.getIfAvailable()` | `@Reference(cardinality = OPTIONAL, policy = DYNAMIC, policyOption = GREEDY)` |
| Encapsulation | Java packages (everything on one classpath) | `Export-Package: none`; private classes cannot even be loaded by other bundles |
| Settings (buffer, pricing rules, hours) | `@ConfigurationProperties("bms.hall")`, change needs restart | ConfigAdmin PID `com.group6.bms.module2.hall`, changed live through `@Modified` (`m2:reconfig`) |
| Data | Spring Data JPA repositories on the shared H2 database | Own H2 tables; Module 4's data only through its service (`listShows`, `listBookings`, `cancelBooking`) |
| Demo interface | REST API + `module2.html` page | `m2:` Gogo shell commands |
| Runtime change | Restart the whole application | `stop 4` / `start 4`: unplug and re-plug Module 2 while Felix keeps running |
| Tests | 30 Spring Boot integration tests (Module 2) | 32 unit tests + live Felix test `module2HallBundleWorksLiveWithModule4InsideOsgi` |
