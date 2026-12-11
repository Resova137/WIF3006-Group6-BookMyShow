# Part 2 Live Demonstration Runbook — Niu Bingkun (22090512)

> **Authoritative Alignment:** Shared Report `Table 9.1` (`Final Report` Tab)  
> **Assigned Slot:** **`0:00 – 6:30`** (6 minutes 30 seconds; satisfies >= 5 min/member requirement)  
> **Scope:** System architecture overview, **Module 4 live demonstration (Spring Boot 3.1 & Apache Felix OSGi R8)** and framework comparison.

---

## 1. Pre-Demo 30-Second Reset & Readiness Checklist

Execute these commands **before pressing Record** so both environments boot cleanly with fresh seeded H2 data (`+48h`, `+6h`, `+1h` shows, 12 seats, 3 F&B combos, 5 promo codes):

```powershell
# Terminal 1 — Start Spring Boot 3.1 on http://localhost:8080
cd "d:\UM\y4s1\WIF3006 COMPONENT-BASED SOFTWARE ENGINEERING\WIF3006-Group6-BookMyShow\spring-boot"
.\mvnw.cmd spring-boot:run

# Terminal 2 — Build (if needed) & launch fresh Apache Felix OSGi R8 shell (auto-cleans felix-cache)
cd "d:\UM\y4s1\WIF3006 COMPONENT-BASED SOFTWARE ENGINEERING\WIF3006-Group6-BookMyShow\osgi"
.\osgi-runtime\run-felix.ps1 -CleanCache
```

Pre-open two browser tabs at 1280×720 or 1920×1080 (100% zoom):
1. `http://localhost:8080/` (Module 4 Interactive Web UI)
2. `http://localhost:8080/swagger-ui/index.html` (OpenAPI 3 endpoints showing preserved upstream + Module 4)

---

## 2. Slide Deck Outline (Slides 1–6 for Slot `0:00 – 6:30`)

- **Slide 1 (`0:00 – 0:30`):** Title & Group 6 Roster — *BookMyShow Extended (Spring Boot 3.1 & Apache Felix OSGi R8)*, Entertainment & Media domain, 5 modules / 25 non-CRUD use cases.
- **Slide 2 (`0:30 – 1:15`):** System Design Overview — Embed `Figure 5.1` (25-use-case UML diagram), `Figure 5.2` (Spring Boot layered component diagram), and `Figure 5.3` (OSGi multi-bundle Service Registry component diagram).
- **Slide 3 (`1:15 – 1:40`):** Module 4 Scope (`M4.1–M4.5`) — Timed seat hold with concurrency lock, promo engine, sandbox checkout (`CARD`/`FPX`/`EWALLET`) with offline ZXing QR (Spring Boot) / QR payload (OSGi), tiered refund cancellation (`80%/50%/0%` on total paid including F&B), and F&B combo bundling (`ShowSeat.isFoodAttached`).
- **Slide 4 (`1:40 – 3:50`):** **[LIVE SCREEN SHARE]** Spring Boot 3.1 Demo (`http://localhost:8080/` + Swagger UI).
- **Slide 5 (`3:50 – 5:45`):** **[LIVE SCREEN SHARE]** Apache Felix OSGi R8 Demo (`run-felix.ps1` Gogo console: `lb`, `bms:demo`, live `stop`/`start` hot-plugging, live `bms:reconfig` ConfigAdmin hot-update).
- **Slide 6 (`5:45 – 6:30`):** Empirical Framework Comparison (Spring Boot vs OSGi vs Traditional Java — referencing `Table 10.1`) & Handoff to Abdul Hafiz (Module 1, `6:30 – 12:00`).

---

## 3. Timed English Narration Script & Live Click/Command Sequence

### Segment A — Opening & Architecture Overview (`0:00 – 1:40`)
> "Good day Dr. Mumtaz. I am Niu Bingkun, Group 6 leader. For our WIF3006 Alternative Assessment under Entertainment and Media, we extended the open-source BookMyShow Spring Boot backend into a five-module system with 25 new non-CRUD use cases across both **Spring Boot 3.1** and **Apache Felix OSGi R8**."
>
> "As shown in our UML component diagrams, Spring Boot organises components as managed beans inside a single flat application classloader with start-up classpath scanning and constructor injection. In contrast, our OSGi implementation packages each module as an independent bundle JAR with strict `Export-Package` and `Private-Package` encapsulation, per-bundle classloaders, and dynamic service wiring via Declarative Services and the OSGi Service Registry."
>
> "I own **Module 4: Booking Lifecycle, Simulated Checkout and Concessions**, covering five non-CRUD use cases: timed seat holds with concurrency protection, promo validation, sandbox checkout with offline ZXing QR (Spring Boot) / QR payload (OSGi) e-tickets, policy-based tiered refunds, and F&B combo bundling linked to `ShowSeat.isFoodAttached`. Let me demonstrate both frameworks live."

### Segment B — Live Spring Boot 3.1 Demonstration (`1:40 – 3:50`)
1. **Show UI (`http://localhost:8080/`):** Point out the three seeded future shows (`+48h` 80% tier, `+6h` 50% tier, `+1h` 0% tier) and sandbox banner.
2. **M4.1 Timed Seat Hold:** Select Show #1 (`+48h`), click seats **`2C`** and **`2D`** (Premium RM 28 each = RM 56), click **Acquire Seat Hold (M4.1)**. Point out the active hold token, expiry timer readout (Expires in 300s), and yellow `HELD` seat badges.
3. **M4.5 F&B Combo Bundling:** Increment **`COMBO_COUPLE`** (`RM 28.00`) to `1`. Explain total gross is now `RM 84.00` and checkout will set `ShowSeat.isFoodAttached = true`.
4. **M4.2 Promo Engine (Negative + Positive):**
   - Click **`EXPIRED50`** -> show structured rejection `PROMO_EXPIRED`.
   - Click **`COMBO15`** -> show `VALID` (`-RM 5.00`, Net Payable `RM 79.00`).
5. **M4.3 Sandbox Checkout (Decline Retry + Success + Offline QR):**
   - Click **Decline Ref (0000)** -> click **Complete Sandbox Checkout** -> show HTTP `402` `SIMULATED_PAYMENT_DECLINED` while the seat hold remains `ACTIVE`.
   - Click **Approve Ref (`VISA-4242`)**, select **`FPX`** (or **`CARD`**), click **Complete Sandbox Checkout** -> show **CONFIRMED** e-ticket card with the **real offline ZXing QR PNG image**, `[F&B]` badges on seats `2C` and `2D`, and `[SIMULATED / SANDBOX]` notice.
6. **M4.4 Tiered Refund & Atomic Seat Release:** Scroll to Confirmed Bookings table, click **Cancel (M4.4)** on the booking -> show **80% refund (`RM 63.20` on `RM 79.00` total paid incl. F&B)**, refund reference, and live seat map immediately restoring `2C` and `2D` to `AVAILABLE` with `foodAttached` cleared.
7. Briefly flash `http://localhost:8080/swagger-ui/index.html` to show all preserved upstream endpoints alongside `/api/v1/module4/*`.

### Segment C — Live Apache Felix OSGi R8 Demonstration (`3:50 – 5:45`)
Switch to Terminal 2 (`g!` prompt) and run each command live while narrating:
1. `lb`
   > "All 13 bundles (System Bundle 0 plus 12 deployed runtime and BookMyShow bundles) are `Active` inside Apache Felix 7.0.5, including `bookmyshow-api`, `module4-booking` and `demo-cli`. Note that `module4-booking` exports zero packages in its `MANIFEST.MF` — every internal class is sealed in `Private-Package` and connects to embedded H2 via `org.h2.jdbcx.JdbcDataSource`."
2. `bms:demo`
   > "Running `bms:demo` executes the exact same five Module 4 use cases inside OSGi: timed seat hold, negative `EXPIRED50` and positive `COMBO15` validation, sandbox `FPX` checkout with `COMBO_COUPLE` updating `is_food_attached=true` and generating the QR receipt, followed by an 80% tiered refund cancellation releasing both seats."
3. **Runtime Hot-Plugging (OSGi's signature advantage over Spring Boot):**
   - Run `stop <module4-id>` -> run `bms:status`
   > "Notice I stopped only `module4-booking` while the Felix container keeps running. Because `demo-cli` binds `BookingLifecycleService` with an optional dynamic volatile `@Reference`, `bms:status` degrades gracefully instead of crashing the JVM."
   - Run `start <module4-id>` -> run `bms:status`
   > "Restarting the single bundle re-registers the service dynamically and restores `[ONLINE]` status in milliseconds with zero application downtime."
4. **Live ConfigAdmin Reconfiguration (`@Modified`):**
   - Run `bms:reconfig 45 90 60` -> run `bms:status`
   > "Using OSGi ConfigurationAdmin with PID `com.group6.bms.module4.booking`, we updated the hold TTL from 300 seconds to 45 seconds and raised refund tiers to 90% and 60% live at run time without restarting any bundle."

### Segment D — Framework Comparison & Handoff (`5:45 – 6:30`)
> "Comparing both implementations empirically against traditional Java: Spring Boot gave faster REST API, JPA, and Swagger turnaround with single-JAR packaging, whereas OSGi required stricter manifest discipline and `JdbcDataSource` wiring but delivered true per-bundle classloader isolation, zero-downtime hot-plugging, and live ConfigurationAdmin updates. I will now hand over to Abdul Hafiz to demonstrate Module 1."
