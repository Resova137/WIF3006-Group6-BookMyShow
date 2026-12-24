# Part 2 Live Demonstration Runbook — Elysia Yung Shi Xi (23004935)

> **Module:** Module 2 — Hall Operations, Smart Scheduling & Dynamic Pricing  
> **Assigned Slot:** `12:00 – 17:30` (5 min 30 s; satisfies ≥ 5 min per member)  
> **Scope:** Live proof that all five Module 2 use cases work (M2.1–M2.5) in **Spring Boot 3.1**, including the links with Module 4. The OSGi section will be added once the `module2-hall` bundle is built.

---

## 1. Before pressing Record

```bash
# Terminal — start Spring Boot on http://localhost:8080 (fresh in-memory data on every start)
cd ~/Documents/Y4S1/WIF3006\ CBSE/WIF3006-Group6-BookMyShow/spring-boot
./mvnw spring-boot:run
```

Wait for these log lines:
- `Seeded BookMyShow Extended starter dataset ...` (Module 4: Hall 1, 12 seats, 3 shows)
- `[Module 2] Seeded demo data: Hall 2 (18 seats) with 3 shows; seats 1A (maintenance) and 3F (VIP) blocked ...`

Open three browser tabs (100% zoom):
1. `http://localhost:8080/module2.html` — Module 2 demo page
2. `http://localhost:8080/` — Module 4 booking page (to show the cross-module links)
3. `http://localhost:8080/swagger-ui/index.html` — "Module 2" section (all endpoints)

Demo data available after start-up:

| Hall | Show | Why it is useful |
|---|---|---|
| Hall 1 (Module 4 seed) | 3 shows (+1h, +6h, +48h) | Real customer bookings via the Module 4 page |
| Hall 2 (Recliner, 18 seats) | Weekday 15:00 *Interstellar IMAX* | Base price |
| Hall 2 | Saturday 13:00 *Interstellar IMAX* | Weekend +20% |
| Hall 2 | Saturday 20:00 *Dune: Part Two* | Weekend +20%, peak +15%; seat 1A blocked (maintenance), 3F blocked (VIP) |

---

## 2. Live samples (in this order)

### M2.1 Showtime conflict & cleaning buffer (≈ 1 min)
1. Hall = **Hall 2**, Show = **Saturday 13:00** → the schedule table shows it ends 15:49 and the **hall is free at 16:09** (169 min + 20 min cleaning).
2. Movie = *Dune: Part Two*, start = **Saturday 15:00** → **Check for Clash** → *Clash found* (overlaps the 13:00 show).
3. Change start to **Saturday 16:09** → **Check for Clash** → *No clash* (starts exactly when the hall is free).
4. Change start to **Saturday 07:00** → **Schedule Show** → error `OUTSIDE_OPERATING_HOURS` (opening hours 09:00–23:30).
5. Say: *"Same time in Hall 1 is not a clash, because the check is per hall."*

### M2.2 Seat map & blocking (≈ 1 min)
1. Show = **Saturday 20:00 Dune** → seat map: **1A red (maintenance)**, **3F purple (VIP)**, others blue with live prices.
2. Click **2C** → Reason MAINTENANCE, note "Spilled drink" → **Block Selected** → 2C turns red.
3. Click **2C** again → **Block Selected** → error `ALREADY_BLOCKED` (rule).
4. **Block History** → shows who/when/why (audit trail).
5. Cross-module proof: on the Module 4 page, choose a Hall 1 show; back on Module 2, block a seat on that same show, then try to hold it on the Module 4 page → refused with **`SEAT_BLOCKED`**.

### M2.3 Dynamic pricing (≈ 1 min)
1. Show = **Saturday 20:00 Dune**, Seat **3A** (premium), booking time blank → **Get Price** → rules listed: Weekend +20%, Peak +15%, plus Early bird −10% if 3+ days ahead.
2. Set booking time to **the same Saturday 18:00** → **RM 38.50** (28 × 1.20 × 1.15 = 38.64 → rounded to RM 0.50).
3. Show = **weekday 15:00**, seat **3A**, booking time the day before → **RM 28.00** (no rules apply).
4. Point at "Rules in force" (all values come from `application.properties`, no code change needed).
5. Cross-module proof: hold a seat on the Module 4 page → the hold subtotal equals the Module 2 price.

### M2.4 Cancel or reschedule (≈ 1 min)
1. On the Module 4 page, make one booking on the Hall 1 **+48h** show (hold seat → sandbox checkout).
2. Module 2 page: Hall 1, that show → **Affected Bookings** → shows the booking reference.
3. **Reschedule** to a clashing time → error `SCHEDULING_CONFLICT`; to a free time → *RESCHEDULED*, booking kept.
4. Reason "Projector failure" → **Cancel Show** → **100% refund** listed for the booking; status **CANCELLED**; seat map shows the show off sale; customer alert "skipped (Module 3 not available yet)".
5. **Change History** → both changes recorded.

### M2.5 Occupancy & utilisation (≈ 45 s)
1. Hall 1 show with bookings → **Show Occupancy** → e.g. *booked ÷ sellable seats*, level, confirmed revenue.
2. Hall 2, Saturday 20:00 → occupancy excludes the 2 blocked seats from sellable seats (16 sellable of 18).
3. Hall 2, Saturday date → **Hall Utilisation** → screening minutes ÷ 900 opening minutes (09:00–24:00), cleaning and idle minutes, average occupancy.

### Close (≈ 15 s)
Show `./mvnw test` result: **BUILD SUCCESS**, 24 Module 2 integration tests passing together with Module 1 and Module 4 tests.

---

## 3. Error codes you can trigger on purpose

| Use case | Action | Expected |
|---|---|---|
| M2.1 | Overlapping start time | `409 SCHEDULING_CONFLICT` |
| M2.1 | Start in the past / 07:00 | `400 START_IN_PAST` / `400 OUTSIDE_OPERATING_HOURS` |
| M2.2 | Block a booked seat / blocked seat / unknown seat | `409 SEAT_ALREADY_BOOKED` / `409 ALREADY_BLOCKED` / `400 INVALID_SEAT_NO` |
| M2.2 | Hold a blocked seat on the Module 4 page | `409 SEAT_BLOCKED` (from Module 4) |
| M2.3 | Price a show that has started | `400 SHOW_STARTED` |
| M2.4 | Cancel twice / reschedule to same time | `409 SHOW_ALREADY_CANCELLED` / `400 SAME_TIME` |
| M2.5 | Unknown show or hall | `404 SHOW_NOT_FOUND` / `404 THEATER_NOT_FOUND` |
