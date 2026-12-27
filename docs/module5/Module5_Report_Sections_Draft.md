# Module 5 report sections (draft for the shared Google Doc)

Draft text for Sections 5.1, 7.5 and 8.5. Paste into the `Final Report` tab and apply the house style (Times New Roman, black text, unshaded white tables). Replace the table number marked `5.?` so it follows the numbering used by the other modules. Section 8.5 lists only tests that have been run, with their recorded results.

---

## 5.1 Module 5: User Authentication, RBAC and Loyalty Membership

**Table 5.? Module 5 use-case summary**

| UC ID | Use Case Name | Main Flow Summary | Key Rules and Exceptions |
|---|---|---|---|
| UC5.1 | User Registration and Authentication | Customer registers with name, email and password; the system stores a BCrypt hash and opens a BRONZE loyalty account. On login the password is verified and a signed JWT (HS256, 1-hour expiry) is returned. | Email must be unique (409). Password 8–72 characters with a letter and a digit. Wrong email or password gives one generic 401 message. Deactivated accounts are refused (403). |
| UC5.2 | Role-Based Access Control | Each request carries the JWT; the system loads the account's current role (ADMIN, CINEMA_STAFF or CUSTOMER) and checks it against the endpoint. Administrators assign roles. | Registration always creates CUSTOMER. Missing or invalid token gives 401; insufficient role gives 403. Customers see only their own data. Admins cannot change their own role or demote the last admin. |
| UC5.3 | Loyalty Points Accrual and Tier Upgrade | After Module 4 commits a booking, Module 5 awards 1 point per RM1 paid and recalculates the tier from lifetime points (SILVER at 500, GOLD at 2,000). | Only CONFIRMED bookings earn points, once per booking reference. Tiers never drop. Points are not reversed on cancellation (Gap 6). |
| UC5.4 | Loyalty Points Redemption | Customer checks the balance and redeems points; 100 points give RM1.00 off. During checkout Module 4 calls Module 5 only after payment validation passes. | Minimum 100 points, in multiples of 100. Insufficient balance is rejected with nothing deducted. A repeated request ID is rejected (409). A failed checkout rolls the deduction back. |
| UC5.5 | Account Deactivation, Reactivation and Audit Log | Administrator deactivates or reactivates an account with a reason; every change is written to the audit log with actor, action and timestamp. | Accounts are never deleted. Already inactive or active gives 409. Deactivation blocks login and invalidates existing tokens immediately. Admins cannot deactivate themselves or the last admin. |

---

## 7.5 Module 5 Implementation Notes

**Spring Boot.** Module 5 sits in `com.example.bookmyshow.module5`, with `model`, `repository`, `dto`, `service`, `controller`, `exception`, `config` and `bootstrap` packages, following Module 4. `AuthLoyaltyServiceImpl` implements the shared `AuthLoyaltyService` contract as a thin adapter over three services built with constructor injection: `AuthService` (registration, BCrypt hashing and login), `UserAccountService` (roles, account status and audit retrieval) and `LoyaltyService` (accrual, tiers and redemption). Three controllers expose 15 endpoints under `/api/v1/module5`: `auth` (register, login), `users` (profile, list, role, deactivate, reactivate, audit log) and `loyalty` (balance, membership, history, accrue, redeem, redemption preview), all documented with `@Tag` and `@Operation`.

**Data.** `UserAccount` shares its key with the existing `users` table through `@MapsId`, so no duplicate user entity was added and Module 4 bookings use the same user id. `LoyaltyAccount` holds the balance, lifetime points and tier with optimistic versioning and row locks. `LoyaltyTransaction` is an append-only ledger whose unique `reference` column stops a booking earning twice or a redemption being processed twice. `AuditLog` records account activity.

**Security.** Spring Security 6.1 runs a stateless JWT filter chain for `/api/v1/module5/**` only, with role checks through `@PreAuthorize`. Other paths keep their previous open behaviour. The signing secret and first administrator come from environment variables, and password hashes never appear in responses or logs.

**Integration.** Module 4 resolves the contract through `ObjectProvider<AuthLoyaltyService>`. Module 5 reads Module 4 bookings through `ObjectProvider<BookingOrderRepository>` to confirm eligibility, so neither module needs the other to start. The shared interface is unchanged in both frameworks.

**OSGi.** The bundle `module5-auth-loyalty` exports no packages. It has three Declarative Services components: `Module5Operations` (database, permission checks and business rules), `AuthLoyaltyServiceImpl` (the shared `AuthLoyaltyService`) and `Module5Commands` (18 Gogo commands under `m5:`). It binds Module 4 with an optional, dynamic and greedy reference and reads its bookings to check that points are due. Passwords use jBCrypt and tokens use Nimbus JOSE + JWT, both embedded in the bundle. Accounts, points and audit records are kept in an H2 file, so they remain after Felix restarts. Row locks and a unique ledger reference prevent double accrual and overspending. OSGi bundles do not share a database transaction, so Module 5 keeps points redeemed at checkout pending until Module 4 confirms or reverses them through `CheckoutRedemptionService`, using a unique reference for each attempt. Redemptions left pending by a crash or a stopped bundle are checked against Module 4's bookings at the next start.

*Figure 7.5.1 (Spring Boot): landscape screenshot of Swagger UI showing the Module 5 endpoints, to be captured from the running application.*
*Figure 7.5.2 (OSGi): landscape screenshot of the Gogo shell showing `lb` and the `m5:` commands, to be captured from the running container.*

---

## 8.5 Module 5 Testing

The OSGi results come from automated JUnit tests, 57 unit tests and 14 tests in a running Felix container. OSGi has no HTTP layer, so it reports the same error codes in the exception message instead of a status code, and booking amounts differ because Module 2 prices the seats.

**Table 8.5 Module 5 test cases**

| Test ID | Description | Test Input | Expected Result | Actual Result | SB / OSGi |
|---|---|---|---|---|---|
| TC5.01 | Registration stores a hash and ignores a requested role | POST register with valid details and `"role":"ADMIN"` | 201, role CUSTOMER, no password fields in JSON, BCrypt hash stored | 201, role CUSTOMER, no password fields, `$2a$` hash stored | Pass / Pass |
| TC5.02 | Duplicate and invalid registration | Same email in upper case; weak password `password` | 409 EMAIL_ALREADY_REGISTERED; 400 INVALID_REQUEST | 409 and 400 with the expected codes | Pass / Pass |
| TC5.03 | Login with wrong and correct password | Wrong password, then correct password | 401 INVALID_CREDENTIALS; then 200 with JWT accepted by `/users/me` | 401, then 200 and profile returned | Pass / Pass |
| TC5.04 | JWT validation | Tampered payload, other signing key, expired token, wrong issuer | All rejected | All four rejected | Pass / Pass |
| TC5.05 | Protected endpoints without a valid token | GET balance with no token or a malformed token | 401 UNAUTHORIZED | 401 UNAUTHORIZED | Pass / Pass |
| TC5.06 | Customer blocked from staff and admin actions | Customer token on list users, change role, deactivate, other user's balance, accrue | 403 FORBIDDEN for each | 403 for each | Pass / Pass |
| TC5.07 | Role assignment and staff limits | Admin promotes user to CINEMA_STAFF; staff lists users and tries to assign a role | 200 promoted; staff list 200; staff role change 403 | As expected | Pass / Pass |
| TC5.08 | Points accrue once on a Module 4 booking | Checkout of 4 Premium seats (RM112); staff accrual for the same booking | 112 points, EARN entry with booking reference; second accrual 409 | 112 points, EARN recorded; 409 POINTS_ALREADY_ACCRUED | Pass / Pass |
| TC5.09 | Tier upgrades | Lifetime points 499, 500 and 2,000 | BRONZE, SILVER, GOLD; redeeming does not downgrade | BRONZE, SILVER, GOLD; stays GOLD after redemption | Pass / Pass |
| TC5.10 | Redemption during checkout | Declined card with 100 points; 200 points with 112 balance; 100 points on RM18 seat | No deduction; 400 LOYALTY_REDEMPTION_FAILED; RM1.00 off, RM17.00 paid | Balance unchanged twice; RM1.00 off and RM17.00 paid | Pass / Pass |
| TC5.11 | Customer redemption is checked and idempotent | 100 points with 29 balance; same request ID used twice with 121 balance | 400 INSUFFICIENT_POINTS; 201 then 409 DUPLICATE_REDEMPTION | 400; 201 (21 left) then 409 | Pass / Pass |
| TC5.12 | Deactivation and reactivation | Admin deactivates with reason, user logs in and reuses old token, admin reactivates | 403 on login, 401 on old token, 409 on second deactivation, login works after reactivation, audit log lists each step | As expected, audit log contains all actions and the reason | Pass / Pass |
| TC5.13 | No points clawback on cancellation | Cancel a booking that earned 28 points | Balance stays 28 | Balance stayed 28 | Pass / Pass |
| TC5.14 | Module 5 adapter absent | Peer service disabled; checkout with 100 points, then without | 503 LOYALTY_SERVICE_UNAVAILABLE, then 201; Module 5 API still works | 503, then 201; registration 201 | Pass / Pass |
| TC5.15 | Checkout fails after points were redeemed (OSGi) | 10,000 points on a seat costing less than RM100; then Module 4 database refuses the booking | Checkout refused, hold stays ACTIVE, points returned | Balance unchanged both times; one REVERSAL entry for each | N/A / Pass |
| TC5.16 | Data survives a container restart (OSGi) | Restart Felix with an empty bundle cache | Same accounts, balance, tier, history and audit log | All identical; no second first administrator created | N/A / Pass |
| TC5.17 | Module 5 stopped and restarted at runtime (OSGi) | Stop the bundle, check out with and without points, start it again | LOYALTY_SERVICE_UNAVAILABLE with points; booking confirmed without; service found again after restart | As expected; staff awarded the missed points once | N/A / Pass |
| TC5.18 | Simultaneous accrual and redemption (OSGi) | 8 accruals of one booking; 8 redemptions of 100 points with 350 balance | One accrual succeeds; three redemptions succeed | 1 of 8 and 3 of 8; 50 points left | N/A / Pass |
| TC5.19 | Undo returns only the failed attempt's points (OSGi) | One paid checkout with 500 points, then two failed attempts and one success with 500 points on another hold; undo repeated 8 times at once and tried for another user | Only the failed attempts are returned, once each; other user's undo refused | Two REVERSAL entries; 1 of 8 undo calls succeeded; other user's balance unchanged | N/A / Pass |
| TC5.20 | Module 5 stopped during a checkout, or a redemption left pending (OSGi) | Stop the bundle after the points are taken, for a checkout that succeeds and one that fails; restart Felix with a pending redemption | Points stay spent if the booking exists, otherwise they are returned | 500 points stayed spent with the booking and were returned without it | N/A / Pass |
