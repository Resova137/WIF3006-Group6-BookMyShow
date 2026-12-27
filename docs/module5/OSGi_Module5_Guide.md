# Module 5 in OSGi: authentication, RBAC and loyalty

Owner: Sanchay A/L Ravindran (24004588). Bundle: `osgi/module5-auth-loyalty` (`com.group6.bms.osgi.module5-auth-loyalty`).
It follows the same business rules as the Spring Boot version.

## Bundle structure

| Class (`com.group6.bms.module5.internal`) | Purpose |
|---|---|
| `Module5Operations` | DS component. Reads settings, opens the database, checks the token and role for each user operation |
| `AuthLoyaltyServiceImpl` | DS component. Registered as `AuthLoyaltyService` and `CheckoutRedemptionService` for other bundles |
| `Module5Commands` | DS component. The `m5:` shell commands |
| `AccountService` | Registration, login, roles, deactivation and reactivation |
| `LoyaltyService`, `LoyaltyPolicy`, `Tier` | Accrual, tiers, redemption, undo and history |
| `JwtTokens`, `AuditLog`, `Role` | HS256 tokens, audit records, role hierarchy |
| `Module5Database` | Connection pool, tables and transactions |

The bundle exports nothing. jBCrypt 0.4 and Nimbus JOSE + JWT 9.37.4 are embedded, so no other bundle sees them.

## Services and references

| Component | Reference | Type |
|---|---|---|
| `Module5Operations` | `BookingLifecycleService` (Module 4) | optional, dynamic, greedy |
| `AuthLoyaltyServiceImpl` | `Module5Operations` | mandatory, so other bundles can obtain the shared service only while Module 5 works |
| `Module5Commands` | `Module5Operations` | optional, dynamic, greedy; commands print `[DEGRADED]` when it is missing |

Module 2 and Module 4 already bind `AuthLoyaltyService` optionally. With Module 5 running, Module 2's staff commands need the id
of a CINEMA_STAFF or ADMIN user, for example `m2:block 1 1A MAINTENANCE 2`. Without it they answer `STAFF_ID_REQUIRED`.

## Security

- Passwords are stored as BCrypt hashes (cost 10) and are never returned or printed.
- Tokens are signed with HS256 and expire after one hour. The signature, algorithm, issuer and expiry are checked. The role is
  read from the database each time, so role changes and deactivation apply to tokens already issued.
- Registration has no role option and always creates a CUSTOMER.
- An administrator cannot change their own role or deactivate themselves. The last active administrator cannot be demoted or
  deactivated, even when two administrators try to demote each other at the same time.
- Shared-service calls come from other installed bundles, which are trusted. `setAccountActiveAndGetAudit` has no actor
  parameter, so its audit entries have no actor. The last-administrator rule still applies.

## Settings

| Environment variable | Framework or system property | Meaning |
|---|---|---|
| `BMS_ADMIN_EMAIL`, `BMS_ADMIN_PASSWORD` | `bms.module5.admin.email`, `bms.module5.admin.password` | First administrator, created once with user id 900001 |
| `BMS_JWT_SECRET` | `bms.module5.jwt.secret` | Signing secret, at least 32 bytes. If missing, a random key is used and users log in again after a restart |
| `BMS_MODULE5_DATA_DIR` | `bms.module5.data.dir` | Data folder. The start scripts use `osgi/osgi-runtime/bms-data` |

Prefer environment variables for secrets, because command-line properties can be seen in the process list. Secrets are not ConfigAdmin
settings, because service properties can be listed in the shell. The loyalty rules are ConfigAdmin settings
(PID `com.group6.bms.module5.auth`: `pointsPerRinggit`, `silverThreshold`, `goldThreshold`, `pointsPerRinggitDiscount`,
`minRedeemPoints`, `redeemBlockSize`) and change without a restart. `jwtTtlSeconds` is read when the bundle starts.

## Data

Modules 2 and 4 use in-memory H2. Module 5 uses an H2 file (`module5.mv.db`), so its data remains after Felix restarts. Tables: `m5_users`,
`m5_loyalty_accounts`, `m5_loyalty_transactions`, `m5_checkout_redemptions` and `m5_audit_logs`. Email and ledger reference are unique. Only one Felix process can
open the file at a time. `bms-data/` is ignored by Git. To reset the demo, stop Felix and delete that folder.

## Module 4 integration

1. Module 4 checks the hold, seats, promo and payment, then calls `redeemForCheckout` with a new unique
   reference for this attempt.
2. Module 5 locks the customer's row, checks the balance, deducts the points and saves the redemption as PENDING.
3. If the checkout fails after that, Module 4 calls `reverseCheckoutRedemption` with the same reference. Module 5 returns the points of that
   attempt once, only to their owner, and adds a `REVERSAL` entry.
4. After the booking is saved, Module 4 calls `confirmCheckoutRedemption`. The points can no longer be returned.
5. Module 4 then calls `accrueLoyaltyPoints`. The contract does not pass a booking reference, so Module 5 finds the
   customer's newest confirmed booking with that total that has not earned points yet.

The two databases do not share a transaction. If a bundle or the process stops between these steps, the redemption stays PENDING.
When Module 5 starts, or Module 4 is bound again, Module 5 looks for the booking in Module 4: if it exists the redemption is confirmed,
otherwise the points are returned.

`CheckoutRedemptionService` exists only in OSGi. `AuthLoyaltyService` is unchanged. Points taken through its `redeemPointsForDiscount`
are final and cannot be reversed; Module 4 uses that method only if another provider does not offer `CheckoutRedemptionService`.

Without Module 5, a checkout with points answers `LOYALTY_SERVICE_UNAVAILABLE` and a checkout without points works normally. Staff can award
missed points later with `m5:accrue`. Cancelling a booking does not change points (Gap 6).

## Shell commands

`m5:register` and `m5:login` ask for the password and hide it while you type. This needs a normal terminal; without one they answer
`NO_CONSOLE`. The password can also be given as the last argument for scripts, but then it is visible on the screen and in the shell history.
The login belongs to the whole Felix process, so everyone using a shell of that process shares it. Use `m5:logout` when you finish.

| Command | Who |
|---|---|
| `m5:help`, `m5:status`, `m5:roles` | everyone |
| `m5:register "<name>" <email> [password]`, `m5:login <email> [password]`, `m5:logout` | everyone |
| `m5:whoami`, `m5:balance`, `m5:membership`, `m5:history`, `m5:redeem <points> <requestId>` | logged-in user, own data |
| `m5:user <id>`, `m5:balance <id>`, `m5:membership <id>`, `m5:history <id>` | own id, or any id for staff |
| `m5:users`, `m5:accrue <userId> <bookingRef>` | CINEMA_STAFF, ADMIN |
| `m5:setrole <userId> <role>`, `m5:deactivate <userId> "<reason>"`, `m5:reactivate <userId> "<reason>"`, `m5:audit <userId>` | ADMIN |

Demo: the `bms:hold` and `bms:demo` commands always book for user 1, so register a customer first (it gets id 1), run `bms:demo`,
then log in as that customer and run `m5:history`.

## Build and test

```powershell
cd osgi
.\mvnw.cmd clean verify
.\osgi-runtime\run-felix.ps1
```

Results on 27 December 2026 (Temurin JDK 21, Windows 11): 109 tests, 0 failures, 0 skipped.

| Suite | Tests |
|---|---|
| Module 2 unit tests (unchanged) | 32 |
| Module 5 unit tests | 57 |
| `FelixContainerIT` | 6 |
| `Module5AuthLoyaltyIT` | 14 |

`FelixContainerIT` now expects 15 bundles. Three of its tests stop Module 5 first, because they check behaviour without it or use a stub.

## Known limits

- There is no distributed transaction. A redemption that could not be confirmed or reversed stays PENDING until Module 5 restarts or Module 4
  is bound again. Until then the customer's balance is lower.
- If the whole process is killed after a booking is saved but before it is confirmed in Module 5, the points are returned at the next start,
  because Module 4 keeps bookings in memory and that booking is lost too. This rule must be reviewed if Module 4 moves to a database on disk.
- Registration has no mobile number, unlike the optional `mobNo` field in the Spring Boot version.
- Module 4 does not check who is asking, so any bundle or shell user can check out a hold for any user id and spend that user's points.
  The Spring Boot version has the same limit.
- Module 4 keeps bookings in memory. After a full Felix restart, staff can no longer award points for older bookings.
- Points can only be earned by users registered in Module 5. For other user ids Module 4 logs `USER_NOT_FOUND` and the booking stays confirmed.
