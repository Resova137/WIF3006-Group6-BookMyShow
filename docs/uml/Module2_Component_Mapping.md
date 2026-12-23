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
