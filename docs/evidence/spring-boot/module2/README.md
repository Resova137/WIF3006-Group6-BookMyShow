# Module 2 Spring Boot Evidence — Elysia Yung Shi Xi (23004935)

Captured on 22 Dec 2026 from the running Spring Boot app (`http://localhost:8080/module2.html` and the Module 4 page `http://localhost:8080/`), using the start-up demo data (Hall 2, shows on Saturday 26 Dec 2026). Every value shown comes from the live REST API, not from mock data.

| File | Use case | What it proves |
|---|---|---|
| `M2_1a_clash_detected.png` | M2.1 | Scheduling *Dune: Part Two* (166 min) at 15:00 in Hall 2 is refused: it overlaps show #5 (13:00–15:49) **plus its 20-minute cleaning gap**. The schedule table shows each show's end time and "hall free at" time. |
| `M2_1b_show_scheduled_after_cleaning_gap.png` | M2.1 | The same movie at **16:09**, exactly when the hall is free, is accepted. Show #7 is created with 18 seats and appears in the schedule between the existing shows. |
| `M2_2a_seat_blocked_maintenance.png` | M2.2 | Seat map of show #6 (Sat 20:00): 1A and 2C blocked for maintenance (red), 3F blocked for VIP (purple); available seats show their live dynamic price. Blocking 2C returns a confirmation and the new blocked-seat total. |
| `M2_2b_module4_refuses_blocked_seat.png` | M2.2 ↔ Module 4 | On the **Module 4** booking page, trying to hold blocked seat 2C fails with `HTTP 409 SEAT_BLOCKED`: Module 4 asks Module 2 (`isSeatBlocked`) before every seat hold. |
| `M2_2c_seat_map_all_states.png` | M2.2 | Seat map after a customer booked 3A and 3B: booked (grey), blocked maintenance (red), blocked VIP (purple) and available seats with prices, plus the totals (13 available, 2 booked, 3 blocked). |
| `M2_3a_module4_hold_charges_dynamic_price.png` | M2.3 ↔ Module 4 | Holding premium seats 3A and 3B on the Module 4 page gives a subtotal of **RM 70.00** (2 × RM 35.00) instead of the fixed 2 × RM 28: Module 4 charges the Module 2 dynamic price. |
| `M2_3b_price_quote_weekend_peak_earlybird.png` | M2.3 | Price quote for premium seat 3C booked 4 days ahead: base RM 28 × 1.20 (weekend) × 1.15 (peak) × 0.90 (early bird) = 34.78 → **RM 35.00**, with every applied rule listed. |
| `M2_3c_price_quote_weekend_peak.png` | M2.3 | Same seat booked on the day (Sat 18:00): no early-bird discount, 28 × 1.20 × 1.15 = 38.64 → **RM 38.50** (rounded to RM 0.50). |
| `M2_4a_affected_bookings.png` | M2.4 | Before cancelling show #5, Module 2 lists its confirmed booking (`BMS-…-D79E`), read from Module 4's bookings. |
| `M2_4b_show_cancelled_full_refund.png` | M2.4 ↔ Module 4 | Cancelling show #5 ("Projector failure") refunds the booking **100% (RM 39.00)** through Module 4 (`cinemaInitiated = true`). The customer alert is skipped and reported because Module 3 is not merged into main yet. |
| `M2_4c_schedule_shows_cancelled_status.png` | M2.4 | The hall schedule now marks show #5 as **CANCELLED**; it no longer blocks the hall for other shows. |
| `M2_5_occupancy_and_hall_utilisation.png` | M2.5 | Show #6: 2 booked ÷ 15 sellable seats (18 total − 3 blocked) = **13.3%**, level LOW, confirmed revenue RM 70.00. Hall 2 on 26 Dec: 332 screening minutes ÷ 900 opening minutes (09:00–24:00) = **36.9%** utilisation, 40 min cleaning, 528 min idle, 1 cancelled show excluded, average occupancy 6.7%. |
| `M2_6_all_tests_build_success.png` | All | `./mvnw test` on 22 Dec 2026: **67 tests, 0 failures, 0 errors, BUILD SUCCESS**. This includes the 30 Module 2 integration tests together with the Module 1, Module 4 and original upstream tests, so Module 2 works without breaking the other modules. |
