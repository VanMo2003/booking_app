# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project overview

`booking_app_be` is the Spring Boot 3.5 / Java 21 backend for a hotel booking platform (graduation
thesis project, repo `VanMo2003/booking_app`). It exposes a REST API under `/booking-app/api/v1`,
backed by MySQL, with JWT authentication, VNPay payment integration, email (Spring Mail) and push
notifications (Firebase Cloud Messaging).

## Commands

Build/run (Windows: use `mvnw.cmd`, Unix: `./mvnw`):

```bash
./mvnw clean package -DskipTests   # build jar
./mvnw spring-boot:run             # run locally (needs local MySQL, see below)
./mvnw test                        # run all tests
./mvnw test -Dtest=BookingAppBeApplicationTests   # run a single test class
./mvnw test '-Dtest=!BookingAppBeApplicationTests' # every test that needs no database
```

`BookingAppBeApplicationTests` is the only test that starts the whole app, so it needs a MySQL
(`SPRING_DATASOURCE_URL/USERNAME/PASSWORD`; the JWT key and every outside service are overridden inside
the test). It catches what unit tests cannot - a bad `application.yaml`, an unwireable bean, an unmappable
entity - and pins that the probe endpoints and `/version` answer without a token (a probe path missing from
`PUBLIC_ENDPOINT_GET` gets 401 from the kubelet and the pod never turns Ready). The GitLab CI job `context`
runs it against a `mysql:8.4` service, in parallel with the unit tests.

Spotless (Palantir Java formatter, tabs=4 spaces-equivalent) runs automatically on `mvn compile`
via the `apply` goal bound to the `compile` phase — there is no separate lint step to remember, but
if formatting drifts, `./mvnw spotless:apply` fixes it directly.

Local run needs a MySQL instance matching `application.yaml` defaults (`localhost:3306/booking_app_db`,
override via `SPRING_DATASOURCE_*` env vars). Full stack (app + MySQL) via Docker:

```bash
docker compose up -d --build      # or ./deploy.sh
docker compose logs -f booking-app
```

Copy `.env.example` to `.env` to override compose defaults (DB creds, JWT signer key, VNPay sandbox
keys, SMTP, Firebase). See [DEPLOY_EC2.md](DEPLOY_EC2.md) for the EC2 deployment sequence.

## Architecture

Standard layered structure, one package per concern under `com.vanmo.booking_app_be`:

- `controller` — thin `@RestController`s; every response is wrapped in `ApiResponse<T>`
  (`success`/`message`/`code`/`data`, see `dto/common/ApiResponse.java`). `ApiResponse.ok(...)` on
  success; failures normally reach `GlobalExceptionHandler` rather than being built by hand. The one
  exception is `AppLinkController`, which returns a plain HTML page.
- `service` (interface) + `service/impl` (implementation) — one interface/impl pair per domain
  entity (e.g. `HotelService`/`HotelServiceImpl`). Controllers depend on the interface.
- `repository` — Spring Data JPA repositories, one per entity.
  Paged lists build their request through `service/impl/Paging.of` (page ≥ 0, size 1-`MAX_SIZE` 100): the
  caller's numbers used to go straight into `PageRequest.of`, so `size=1000000` loaded a whole table.
- `entity` — JPA entities; enums for status/role fields live in `entity/enums` (`Role`,
  `BookingStatus`, `PaymentStatus`, `RoomStatus`, `HotelStatus`, `PayrollStatus`, `PaymentMethod`,
  `ApprovalStatus`, `NotificationType`, `DishCategory`, `ChatSide`).
- `dto/request`, `dto/response` — request/response DTOs, one class per operation (`XCreateRequest`,
  `XUpdateRequest`, `XResponse`, `ListXResponse`) rather than shared/generic DTOs.
- `mapper` — MapStruct interfaces (`@Mapper(componentModel = "spring")`) converting between
  entities and DTOs; injected into services like any other Spring bean. Associations that need
  extra query/service logic are marked `@Mapping(target = "...", ignore = true)` and populated
  manually in the service layer.
- `config` — security (`SecurityConfig`, `CustomJwtDecoder`, `JwtAuthenticationEntryPoint`),
  CORS/web (`CorsConfig`, `WebConfig`), VNPay (`VNPayConfig`), and `ApplicationInitConfig`, which
  creates the `admin123` ADMIN account on startup if none exists - password from `ADMIN_INITIAL_PASSWORD`,
  or a generated one logged once when that is unset (it used to be the hardcoded `admin123`) - logs an ERROR
  on every start for any ADMIN still on a well-known password (`WELL_KNOWN_PASSWORDS`), and marks
  pre-approval hotel chains as `APPROVED`.
- `security` — `AccessGuard`, the one place hierarchy/ownership authorization checks live (see
  below); called from the service layer, not controllers.
- `event` — Spring application events and their after-commit listeners (push, review email, chat
  fan-out); see *Notifications, push and email* and *Guest ↔ hotel chat*.
- `websocket` — the chat socket (`ChatWebSocketHandler`, `ChatHandshakeInterceptor`,
  `ChatSessionRegistry`), registered by `config/WebSocketConfig`.
- `ai` — model calls (Gemini by default, Claude or any OpenAI-compatible server): chat receptionist and
  natural-language search; see *AI features*.
- `exception` — `AppException` + `ErrorCode` enum (numeric app-level codes, distinct from HTTP
  status) are the standard way to fail a request; `GlobalExceptionHandler` maps these (and
  validation/upload-size/access-denied errors) to `ApiResponse.fail(...)`. It has a catch-all
  `Exception` handler returning 500 with a generic Vietnamese message and an 8-character reference - the
  cause goes to the server log under that reference, never to the caller (it used to answer
  `"Unexpected error: " + ex.getMessage()`, leaking SQL and server paths, with code 403).
  `IllegalArgumentException`/`IllegalStateException` thrown by the services carry messages written for the user
  ("Booking already paid") and come back as 400 with the message as is; `NoResourceFoundException` is a 404 (an
  anonymous probe of `/uploads/<anything>` bypasses security and used to be a 500 with a stack trace), and
  unsupported method / media type are 405 / 415 (`GlobalExceptionHandlerTest`). A `DataIntegrityViolationException` (a unique or foreign
  key said no) is `DATA_CONFLICT` (1025, 409) with the constraint text in the log only. An entity's own Bean Validation failing at save
  (`ConstraintViolationException`, or wrapped in `TransactionSystemException` at commit) is a 400 naming the field
  (`handleEntityValidation`); a transaction failure with no violation inside stays a 500. Also mapped instead of the catch-all: a missing required id
  (`findById(null)` -> `InvalidDataAccessApiUsageException`, 400), an upload without its parts or sent as JSON (400),
  `Accept` without JSON (406), and MySQL's "too long", "out of range" and "cannot be null" column errors (400, code
  402 with the field, which the app labels). Free-text request fields get
  an `@Size` matching what the column holds (booking `note`, review `comments`: 2000) - past a `TEXT` column's 64 KB
  the insert used to fail as a 500. Money fields (room price, service unit price, booking total and service lines,
  salary, payslips, manual report rows) carry `@PositiveOrZero` and quantities/capacity `@Positive`
  (`NonNegativeMoneyTest`) - a negative room price made negative booking totals that the revenue reports summed. A caller's own mistake needs its
  own handler to come back as 400: wrong parameter type (`MethodArgumentTypeMismatchException`), a missing required query
  parameter (`MissingServletRequestParameterException`) and an unreadable body
  (`HttpMessageNotReadableException`) are mapped explicitly - add one when a new endpoint can fail that
  way (`AiControllerTest` pins the AI endpoints' HTTP behaviour).
- **Messages reach the user as written, in Vietnamese.** The app shows `message` as it comes (it only still
  translates English text from older servers), so a new `AppException`/`IllegalArgumentException` message is written
  in Vietnamese for the user. `ErrorCode` defaults and `src/main/resources/ValidationMessages.properties` (the
  validator's own messages - Hibernate Validator has no Vietnamese bundle) are Vietnamese too; a validation error is
  `"field: <predicate>"` and the app puts its own label on the field. A not-found whose message has no Vietnamese in
  it (a developer note like "Booking not found id=5") is answered with the `NOT_FOUND` default
  (`GlobalExceptionHandler.userMessage`). Likewise a 400 from an `IllegalArgumentException`/
  `IllegalStateException` whose message has no Vietnamese in it is a library's ("Failed to convert...") and is answered
  with the `BAD_REQUEST` default, the original logged (`rejection`); "No enum constant ...Role.BOSS" becomes
  "Giá trị không hợp lệ: BOSS". So a message meant for the user must be Vietnamese, or it will not be shown. Anything that writes a response by hand must set UTF-8 - the 401 entry
  point wrote through an ISO-8859-1 writer and turned the Vietnamese into question marks (`EntryPointEncodingTest`).
- `scheduler` — `PaymentExpireScheduler` polls every 60s to expire stale pending-payment bookings.
- `utils` — `VNPayUtil`, `AppLinks` (app deep links), `NotificationMessages` (notification copy).

### Multi-tenant hierarchy: chain → branch → staff

Three levels, each tied to an `Account` by role:

1. **`HotelChain`** ("khách sạn") — one `HOTEL_OWNER` account owns exactly one chain
   (`HotelChain.account`, `@OneToOne`). The chain doubles as the owner's registration: it carries the
   contact details and the admin's review state (see *Owner registration and admin review*).
2. **`Hotel`** ("cơ sở"/branch — the entity keeps its original name; it is NOT the chain) —
   `@ManyToOne` to `HotelChain`, plus `Hotel.account` is the branch's `HOTEL_MANAGER`
   (`@ManyToOne`, not unique — one manager can run several `Hotel` rows, all of one chain: a manager already running
   another chain's branch is refused at branch creation, `HotelServiceImpl.checkManagerFree`). `Room`, `Amenity`,
   `Service`, `HotelImage`, `Employee`, and `Booking` all hang off `Hotel` exactly as before this
   hierarchy was added — none of those FK names or the `/hotels`, `/rooms?hotelId=` etc. REST
   contracts changed. `Dish` (the branch's food menu, see *Food menu*) and `Tour` (see *Tours*)
   hang off `Hotel` the same way.
3. **`Employee`** (`STAFF`) — already scoped to exactly one `Hotel` via `Employee.hotel`; created
   exclusively through `POST /employees` (which internally creates the backing `STAFF` `Account`),
   never directly via `POST /accounts`. Staff may read the branch's team list, but a STAFF caller gets `salary` only on their own
   row (`EmployeeServiceImpl.withoutOthersSalary`, `StaffSalaryVisibilityTest`).

`ADMIN` can read everything but is review-only (see *Admin is review-only*).

Deleting is guarded with a reason the owner can act on: a branch with any booking is refused ("tạm ngừng" it
instead - bookings are the revenue history), and a chain that still has branches is refused. Rooms and services that were ever on a
booking are refused the same way (a room goes to MAINTENANCE instead). An employee with payslips is not
deleted either: payslips cascade with the employee and the profit reports read them. The shared catalog is guarded the same way: a room type still on rooms or a position still held by an employee is
refused (`CatalogInUseTest`), and so is a tour with PENDING/CONFIRMED orders (switch it off instead - an order keeps
only the name once `tour_id` is set null). Both used to reach the
foreign key and answer 409 "duplicate data".

### Food menu

`Dish` (`dishes` table: name, description, price, `DishCategory` enum, `pathImage`, `available`)
belongs to one `Hotel` branch and is removed with it (`Hotel.dishes`, cascade + orphanRemoval).
`DishController` (`/dishes`) reads are public (`GET /dishes?hotelId=`, `GET /dishes/{id}` — both
in `PUBLIC_ENDPOINT_GET`); create/update/delete/image-upload go through
`AccessGuard.requireBranchManagerEditor`, so only the branch's `HOTEL_OWNER`/`HOTEL_MANAGER` write
it — `STAFF` and `ADMIN` are read-only, unlike rooms/amenities/services where staff may edit
(`@PreAuthorize` on the write methods repeats that). `PUT /dishes/{id}` is a partial update
(`DishUpdateRequest` fields are all optional, mapper uses `NullValuePropertyMappingStrategy.IGNORE`),
so `{"available": false}` alone toggles "sold out"; a blank `pathImage` clears the photo.
`POST /dishes/{id}/image` takes a single multipart part named `file`. `DishServiceImpl` sorts the
list by `DishCategory` declaration order (the menu's reading order), then name — keep new enum
values in that order. Dishes are menu-only: nothing links them to bookings or billing. `CUSTOMER` is
unaffected by this hierarchy (global accounts, can book at any branch).

### Tours

`Tour` (`tours` table: name, description, `price` per guest, free-text `duration`/`departure`/
`includes`, nullable `maxGuests` = no limit, `pathImage`, `available`) follows the *Food menu* pattern
exactly: `Hotel.tours` cascade + orphanRemoval, `TourController` (`/tours`) public reads in
`PUBLIC_ENDPOINT_GET`, writes through `AccessGuard.requireBranchManagerEditor` + `@PreAuthorize`
(owner/manager only), partial `PUT`, single-part `file` image upload. `TourUpdateRequest` has two
"clear" conventions the mapper can't express with IGNORE: `maxGuests: 0` → null (no limit) and a
blank string clears a text field or the photo (`TourServiceImpl.blankToNull`). The list sorts
available tours first, then price, then name.

Tours also carry what guests browse by: `destination` (free text, what the public search matches), `themes`
(`TravelTheme`, element collection `tour_themes`), an ordered `itinerary` (`ItineraryStep` embeddables in
`tour_itinerary`), `childPrice` (null = adult price), `cancellationPolicy`, `featured`, and a promotion
(`discountPercent` 1-90 until `promotionEndsAt`; 0 switches it off). `TourPricing` is the one place a day's
price is worked out (Vietnam date); `TourResponse` carries `onSale`/`salePrice`/`saleChildPrice`. Public
`GET /tours/search` (q over name/destination/branch address - MySQL's collation ignores accents -, theme,
maxPrice, paged), `/tours/destinations` and `/tours/home?interests=` (`TourDiscovery`: featured, deals,
forYou) only list available tours of active branches.

A tour is sold as a **tour + stay package**: `TourRoom` (`tour_rooms`, unique tour/room, both FKs
`ON DELETE CASCADE`) lists the branch rooms the package uses and `Tour.stayNights` (column default 1) the
nights from the tour date. `TourServiceImpl.setRooms` writes only the difference (re-inserting a pair
removed in the same flush would hit the unique key - Hibernate inserts before deletes). Public
`GET /tours/{id}/rooms/available?date=` (`TourBookingService.availableRooms`) applies the hotel-page rule:
not MAINTENANCE and not in an overlapping PENDING/CONFIRMED booking.

**Orders, vouchers, interests, guest pushes.** An order has `guests` (total) and `children` (≥ 1 adult);
`unitPrice`/`childUnitPrice` are `TourPricing`'s on the booking day. `voucherCode` goes through
`VoucherService.reserve` (`VoucherRules`: dates, chain/branch, usage limit, once per guest by default, min
order) and its discount comes off `tourAmount`, so revenue reports stay net; cancelling releases the use.
`Voucher` (`vouchers`, unique code, chain-wide or one branch) is written by the chain owner or that branch's
manager; `GET /vouchers/available` is public, `POST /vouchers/check` previews a discount. A new running voucher
pushes `PROMOTION` to guests who ordered at the chain; a tour going on sale pushes it to guests whose
`Customer.interests` (`/customers/me/interests`) share a theme. `TripReminderScheduler` (18:00 Vietnam) sends
`TRIP_REMINDER` for tomorrow's tours and check-ins; `BookingServiceImpl` sends `BOOKING_UPDATED` when the
branch confirms or cancels a guest's room booking. Deep links: `AppLinks.tour`, `AppLinks.booking`.

`TourBooking` (`tour_bookings`) is a guest's tour order, paid at the hotel: it copies `tourName` and
`unitPrice` at booking time and keeps `tour_id` with `ON DELETE SET NULL` (also `conversation_id`,
`handled_by_account_id`, `booking_id`); hotel and customer cascade. For a tour with rooms the guest must
pick package rooms that are free for the whole stay and sleep everyone; `place` then creates a normal
`Booking` (`bookRooms`: CASH/UNPAID, note "Phòng kèm đơn tour #id") so availability, the desk and reports
see it, stores `tourAmount`/`roomAmount`/`stayCheckout`, and confirm/cancel of the tour order push the
same status to that booking. `BookingServiceImpl.cancelBooking` refuses a booking that belongs to an open
tour order (1020) - cancel the tour order instead. `TourBookingServiceImpl.place` is the one place
an order is created - `POST /tour-bookings` (customer for themselves) and the assistant's
`placeFromChat` both go through it: tour available, date today..+365 days (Vietnam time), 1-50 guests,
`Tour.maxGuests` is seats **per departure** summed over open (PENDING/CONFIRMED) orders that day, and the
same guest/tour/day returns the open order instead of a duplicate (different head count → error); otherwise a
guest with `MAX_OPEN_ORDERS` (5) `PENDING` orders is refused (`checkOpenOrders`, `TourOpenOrdersTest`) - open
orders hold seats, so one account could fill every departure. Errors
are `TOUR_BOOKING_INVALID` (1020) with a Vietnamese message, because the same text is fed back to the
model. Confirm/complete/cancel: branch team via `requireBranchEditor` (admin read-only); the guest may
cancel their own open order until the tour day (`TourBookingServiceImpl.checkGuestCancel`, `TourGuestCancelTest`); a hotel-side cancel needs a reason. Notifications go through
`NotificationService.notifyAccounts(accessGuard.branchTeam(hotel), …)` - owner, manager and staff,
the same list the chat fan-out uses - or to the guest's account, with deep link
`AppLinks.tourBooking(id)`.

### Auth & authorization

JWT-based, HMAC-SHA512, via `spring-boot-starter-oauth2-resource-server` configured as a resource
server with a custom `NimbusJwtDecoder` (`SecurityConfig.jwtDecoder`). Roles are the five
`Role` enum values (`ADMIN`, `HOTEL_OWNER`, `HOTEL_MANAGER`, `STAFF`, `CUSTOMER`), carried as JWT
authorities with no prefix (`ROLE_HOTEL_MANAGER`, etc.) and JWT `sub` = username. Only a small
allowlist in `SecurityConfig` (`PUBLIC_ENDPOINT_GET`, `PUBLIC_ENDPOINT_POST` — login/introspect/
refresh/account-create/owner-registration endpoints (no upload endpoint is public), the browse surface, `/app-links/{target}`,
plus `/ws/chat`, which authenticates its own upgrade, and `GET /ai/status` / `POST /ai/search`) is open;
every other endpoint requires authentication. `/uploads/**` is excluded from the security
filter chain entirely (served as static files, see `file.upload-dir` in `application.yaml`).

CORS has two halves that must stay together: `CorsConfig` publishes a `CorsConfigurationSource` bean and
`SecurityConfig` enables `.cors(Customizer.withDefaults())`. The MVC mapping alone is not enough - a
preflight `OPTIONS` hits the security chain first and carries no token, so without the `.cors(...)` line it
is answered 401 and the Flutter web build never gets to send the real request.

**JWT signing key** (`config/SigningKeyCheck`, checked once before the first request): shorter than 64 bytes
stops the app (HS512 needs 512 bits); a key known to have been published - the old `docker-compose.yml` default
and the `.env.example` placeholder, kept here only as SHA-256 - logs an ERROR on every start. The cluster was
found running on that compose default, i.e. anyone who had read the repository could sign a token for any
account with no password. `docker-compose.yml` no longer has a default (`${JWT_SIGNER_KEY:?...}`), so compose
stops with a message instead of silently using a public key (`SigningKeyCheckTest`).

**A missing or unreadable token is just invalid**: `verifyToken` answers `UN_AUTHENTICATED` for a null, blank or
unparsable token (`UnreadableTokenTest`) - it was a NullPointerException / ParseException, a 500, from
`/auth/introspect` and `/auth/refreshToken`.

**Only access tokens open the API.** `CustomJwtDecoder.requireAccessToken` refuses a JWT whose `token_type` is not
`ACCESS` (`AccessTokenOnlyTest`; folder 08 sends a refresh token as bearer and expects 401). The refresh token has the
same subject and scope but lives 7 days, and it used to work as a bearer token on every endpoint.

**A password change needs the current password** (`AccountUpdateRequest.currentPassword`, else 1008), and a wrong one
counts against `WRONG_CURRENT_PASSWORD_PER_HOUR` (5) per account (`TOO_MANY_REQUESTS`): before, any held session
could set a new password and keep the account for good (`AccountPasswordChangeTest`).

**A password change ends every earlier session.** `AccountServiceImpl.update` stamps `Account.credentialsChangedAt`;
`AccessGuard.currentAccount` refuses (401) a token issued before it and `refreshToken` will not renew one, so a stolen
session dies with the password instead of living on for the refresh token's 7 days. The holder signs in again; the
app has no password screen yet, so nothing there depends on staying signed in.

**Logout and revoked tokens.** An access token and its refresh token share a `jti`, and logout is called with the
*access* token - so `logout` now revokes the `jti` until the refresh token's expiry (`revokeUntil`: issue time +
`jwt.refreshable-duration`), not the access token's 10 h; before, a logged-out refresh token was only kept dead by
the fact that nothing ever deleted a row. `InvalidatedTokenCleanupScheduler` (03:30) deletes rows older than one
full refresh lifetime past their stored expiry: rows written before the fix carry the 10 h expiry, and deleting them
at that time would revive their refresh token (`InvalidatedTokenCleanupSchedulerTest` walks every hour of a refresh
token's life to pin this).

**Anonymous sign-ups are capped per client address** through `RequestRateLimiter` (`TOO_MANY_REQUESTS`, 1023):
`POST /accounts` when nobody is signed in (`app.signup.accounts-per-hour`, default 30) and `POST
/owner-registrations` (`owners-per-hour`, default 10 - each one also notifies every admin). The Postman suite
creates 9 and 2 per run from 127.0.0.1, so the defaults allow three runs an hour.

**The public allowlist is checked against real endpoints.** `PUBLIC_ENDPOINT_GET/POST` are `public static` so
`BookingAppBeApplicationTests.everyPublicPathIsARealEndpoint` can match every entry against the controller mappings
Spring registered (`{var}` and `*` count as the same wildcard). An entry with nothing behind it is public by
accident the day someone maps that path - it found `POST /storage/upload`, which no controller served.

**Password changes are hashed in the service.** `AccountMapper.updateEntity` ignores `password` and
`AccountServiceImpl.update` encodes it. MapStruct used to copy it as is: a changed password was stored in plaintext
and its holder was locked out (bcrypt never matches plaintext). `ApplicationInitConfig` repairs what that left on
every start - any stored password that is not a bcrypt hash (`isBcrypt`) *is* the password, so it is hashed in
place (`hashPlaintextPasswords`) and the holder logs in with what they set. That runs before the well-known-password
check, which can only judge bcrypt hashes (`AccountPasswordChangeTest`, `AccountMapperPasswordTest`).

**Usernames** follow the app's rule on the server too (`AccountServiceImpl.checkUsername`: 6-50 characters, no
whitespace; `UsernameRuleTest`) - customer sign-up took an empty name or one with a trailing space that then never
matched at login. A taken name is a 400 (it was a 404 "not found").

**Password policy** (`security/PasswordPolicy`, checked in `AccountServiceImpl.createAccount` and `update`, so
customer sign-up, owner registration, a new staff login and a password change all go through it): at least 8
characters, not the username, not on `COMMON` - `WEAK_PASSWORD` (1024) with the failed rule in Vietnamese. Before
it the only check was the owner form's 6 characters, and 9 of 14 accounts in the cluster opened with a guessable
password. Deliberately no composition rules, which mostly produce `Password1!`. The admin seeding bypasses it on
purpose (`ADMIN_INITIAL_PASSWORD=admin123` for laptops, ERROR logged); the Postman suite sets `Bk-Postman-2026!`.

**Login hardening** (the API is reachable from the Internet through ngrok). `LoginThrottle` caps *failed*
logins at 5 per username and 20 per client address in 15 minutes (`LOGIN_RATE_LIMITED`, 1021, 429); only
`INCORRECT_ACCOUNT_OR_PASSWORD` counts, a success clears its username's counter, keys are bounded
(`MAX_KEYS`) because callers choose them (`LoginThrottleTest`). `AuthenticationServiceImpl.authenticated` runs
bcrypt against `TIMING_DUMMY_HASH` when the username does not exist: before, an unknown name answered in ~8 ms
and a real one in ~35 ms, so timing alone listed valid usernames. `server.forward-headers-strategy: native` makes
`getRemoteAddr()` the real client behind ngrok / ingress (Tomcat's RemoteIpValve trusts `X-Forwarded-For` only
from internal addresses and reads it right to left, so a client cannot spoof its own address) - without it every
anonymous caller shared the proxy's address, one login counter and one `AiRateLimiter` bucket.

**Health probes** (Spring Boot Actuator): only `health` is exposed, with no details.
`/actuator/health/liveness` never checks the database and `/actuator/health/readiness` does
(`management.endpoint.health.group.readiness.include: readinessState,db`) - the Kubernetes liveness probe must not
depend on MySQL, or a dead database makes the kubelet restart a healthy app in a loop. The mail health indicator is
off, so a slow SMTP server never marks the app unhealthy. All three paths sit in `PUBLIC_ENDPOINT_GET` because the
kubelet calls them without a token. Hikari's `connection-timeout` is 5 s (default 30 s) so readiness answers DOWN in
about 5 s instead of hanging for 30. `GET /version` (public) returns the image's commit SHA (`APP_VERSION`, baked in
by the CI build arg `GIT_SHA`).

Coarse "who is even authenticated" gating stops at `SecurityConfig`; everything ownership-shaped
(does this manager actually run this branch, does this staff member belong to this branch, does
this owner's chain contain this branch, has this owner been approved) is enforced by
`security/AccessGuard.java`, called at the top of the relevant `service/impl/*` methods —
`requireChainOwner`, `requireOwnChain`, `requireApprovedOwner`, `requireBranchManagerOrAbove`,
`requireBranchStaffOrAbove`, `requireBranchEditor`, `requireBranchManagerEditor`,
`requireBranchTeam` (chat: owner/manager/staff of the branch, never admin), `requireSelfOrAdmin`,
`requireAdmin`. It resolves the caller via `SecurityContextHolder` +
`AccountRepository.findByUsername`, and rejections throw `AppException(ErrorCode.UN_AUTHORIZED)`
(403) — or the more specific `OWNER_NOT_APPROVED` / `ADMIN_READ_ONLY` (also 403). A few
`@PreAuthorize("!hasAuthority('ROLE_STAFF')")` annotations on `@DeleteMapping` methods
(Room/Amenity/Service/Booking) exist as defense-in-depth alongside the service-layer check, not
instead of it — `GlobalExceptionHandler` maps the resulting `AccessDeniedException` to 403 too.
`POST /accounts` stays public for `role=CUSTOMER` self-signup; every other role is gated inside
`AccountServiceImpl.create()`'s role-creation matrix: `HOTEL_OWNER` is rejected there (owners
self-register through `POST /owner-registrations`), `ADMIN` can't be created at all (only the seeded
one exists), `HOTEL_MANAGER` needs an *approved* owner, and `STAFF` must go through `/employees`.

**Bookings: what a guest may and may not set.** `POST /bookings` used to take the total and the status from the
request and trust the room/service ids, so a guest could book at 1 đ, or create the booking already `CONFIRMED` or
`COMPLETED` (counted in revenue); `PUT /bookings/{id}`, `/confirm` and `/complete` let a guest act on their own
booking like the branch. Now: every room and service must exist and belong to the booking's branch, a room in
`MAINTENANCE` is refused (`roomsOf`/`servicesOf`); a guest's booking is always `PENDING` at the server's own price
(`quote`: each room's price × nights + each service once); the front desk may agree a price and create `PENDING` or
`CONFIRMED`, nothing else; a guest's `PUT` may change only the note (`changesMoreThanTheNote` - the app only offers
that screen to the branch team), and confirm/complete are refused to guests (`requireBranchSide`); cancel stays, except that a guest cannot cancel a PAID booking (no refund is recorded, and the money left every
revenue report) or one whose check-in day has come (`checkGuestCancel`, `GuestCancelRuleTest`) - the branch still can.
A guest's own booking is also capped like a chat booking (`checkGuestStay`: `MAX_NIGHTS` 30, check-in at most
`MAX_STAY_DAYS_AHEAD` 365 days out, `BookingStayLimitTest`) - an unpaid cash booking has no deadline, so one account
could otherwise hold a room for years; the front desk is not capped. For the same reason a guest holds at most
`MAX_OPEN_GUEST_BOOKINGS` (5) `PENDING` bookings at once, across branches - the chat assistant's
`placeRoomsFromChat` counts the same cap. A branch switched off
(`Hotel.active = false`, shown as `INACTIVE` / "tạm ngừng nhận đặt phòng") takes no guest bookings - app, chat
assistant or tour order (`requireOpenForGuests`); the front desk still may. Confirm / cancel / complete on a booking already in a final state is a 400 with a
Vietnamese message (they were 404s), and cancelling a cancelled booking is refused - it used to overwrite
`canceledAt`/`canceledBy`, which the cancellation report reads, and notify the guest again. The branch's `PUT /bookings/{id}` cannot change the status either (only the
three buttons do - it could cancel without `canceledAt`/`canceledBy`, or revive a cancelled booking on resold rooms),
takes only a note on a cancelled or completed booking, and now really applies `bookingRooms`/`bookingServices`
(the mapper ignored them, so the edit screen saved a new total for rooms the booking did not have): rooms and
services must be the branch's, new dates or rooms are checked against the other bookings
(`BookingRoomRepository.existsRoomBookedByOthers`), and a tour package's rooms change through the tour order.
A changed stay sent without `totalAmount` is priced again with `quote`. `Booking.bookingServices` has `orphanRemoval` for this. Every path that books rooms - `create`, `update`, `placeRoomsFromChat`, a tour
order's package rooms - first takes row locks on those rooms (`RoomRepository.lockForBooking`, `SELECT ... FOR UPDATE`
in id order) inside its transaction and only then checks availability: nothing in the schema forbids overlapping
stays, so two simultaneous requests for one room used to both pass the check and both be saved. The same race is closed for tour
seats (`TourRepository.lockById` before summing a departure's open orders) and voucher uses
(`VoucherRepository.lockByCode`/`lockById` in `reserve`/`release`, where `usedCount + 1` on an unlocked read let two
orders take the last use). Request DTO fields with an initializer
(`boolean active = true`) carry `@Builder.Default`: without it Lombok's builder drops the default, which is how every
staff account came to be created with `status = false`. Update DTOs use `Boolean`, never `boolean`, for flags (`HotelUpdateRequest.active`,
`AmenityUpdateRequest.common`; `OmittedFlagTest`): a primitive that a PUT left out arrived as false and switched the
branch off, because the mapper's "ignore null" cannot see a primitive.
A guest may not set `PAID` (or touch a paid booking) through `PUT /bookings/{id}/payment-status`
(`checkGuestPaymentStatus`; folder 08 pins it) - it used to let a guest mark their own booking paid; in a guest's
session that method is only the VNPay callback recording FAILED/UNPAID. **VNPay** charges the booking's own total (`PaymentServiceImpl.payableVnd`) - the `amount` parameter is accepted for
old app builds and ignored - and the callback marks a booking `PAID` only when `vnp_Amount` equals that total
(`PaymentController.paidInFull`); once a booking is PAID the callback changes nothing and answers `PAYMENT_ALREADY_DONE`
(`alreadySettled`, `PaymentReplayTest`) - a signed callback URL can be replayed, and an old failed one or any one past
the payment window used to flip a paid booking back to UNPAID/FAILED; before, a URL could be created for any amount, paid, and the signed callback
marked the booking paid (`BookingTamperingTest`). Creating the payment URL is also guarded now
(`PaymentServiceImpl.mayPayFor`: a guest only for their own booking, anyone else through `requireBranchEditor`) - it
reopens a FAILED payment and pushes the 15-minute deadline forward, so any account could keep a stranger's unpaid
booking from expiring (`PaymentOwnershipTest`).

`BookingServiceImpl` is the one place `AccessGuard` isn't the whole story: bookings are created
and read by both staff (scoped to their branch) and customers (self-service, any branch), so its
mutation/read methods check `Role.CUSTOMER` first (must be booking for their own `Customer` record)
and fall back to a branch check otherwise: `requireBookingAccess` (`requireBranchStaffOrAbove`) for
reads, `requireBookingEditor` (`requireBranchEditor`, admin refused) for every write - create,
update, confirm/cancel/complete, payment status/method, the VNPay callback's writes - and
`requireBranchManagerEditor` for delete. Use the editor variant for any new booking write.
`GET /bookings?customerId=` for the branch side lists only the guest's stays at branches the caller can see
(`AccessGuard.canSeeBranch`, the yes/no form of `requireBranchStaffOrAbove`); it used to hand any staff account the
guest's whole history at every chain. The guest and admin still see all of it.

### Owner registration and admin review

Hotel owners sign themselves up: public `POST /owner-registrations` creates the `HOTEL_OWNER`
account and its `HotelChain` in one transaction, with the contact details (`ownerName`, `email`,
`phone`, `address`) and `approvalStatus = PENDING`. The review state lives on `HotelChain`
(`approvalStatus`, `rejectionReason`, `submittedAt`, `reviewedAt`) because the chain *is* the hotel
being reviewed, and the login response already carries `hotelChain`, so the app knows the state
without an extra call.

- A pending or rejected owner can log in, read `GET /owner-registrations/me` and resubmit with
  `PUT /owner-registrations/me` (both guarded by `AccessGuard.requireOwnChain()`), nothing else:
  `requireChainOwner` and `requireApprovedOwner` throw `OWNER_NOT_APPROVED` (1011) until an admin
  approves, which blocks branches, managers, reports and chain edits.
- Admins work the queue with `GET /owner-registrations?status=PENDING` (oldest first),
  `GET /owner-registrations/{id}`, `PUT /owner-registrations/{id}/approve` and
  `PUT /owner-registrations/{id}/reject` (`reason` required). Only `PENDING` rows can be decided
  (`REGISTRATION_NOT_PENDING`, 1013). A resubmission keeps the previous `rejectionReason` as
  history; editing a still-pending submission doesn't notify admins again.
- `POST /hotel-chains` (an owner without a chain, e.g. after deleting it) also creates a `PENDING`
  chain, and only the owner account itself may call it.
- Chains that existed before this flow are set to `APPROVED` on startup
  (`HotelChainRepository.approveLegacyChains`, called from `ApplicationInitConfig`);
  `HotelChain.isApproved()` treats a null status as approved as well.

### Admin is review-only

`ADMIN` still reads everything, but no longer creates or edits branch content or accounts: rooms,
room images, amenities (and room-amenity links), services and staff (`POST /employees` mints a
login) go through `AccessGuard.requireBranchEditor` / `requireBranchManagerEditor`, which reject
`ADMIN` with `ADMIN_READ_ONLY` (1012). Bookings and their `/bookingRooms` / `/bookingServices` lines
are the same: admins read them but can't create, edit, confirm, cancel, complete, pay or delete
them. The direct `POST /bookingRooms` / `/bookingServices` also require the room or service to belong to the
booking's branch (`requireSameBranch`, `BookingLineBranchTest`) - the guard used to look only at the booking, so a
branch could block another branch's room on its calendar. They also apply the booking's own rules now (`checkRoomFits`, `DirectBookingRoomRulesTest`): no line on a cancelled or completed booking, no room under maintenance, and the room is locked and checked against the other bookings' nights like `POST /bookings`; a service line sent without quantity/total gets 1 and the service's price. The same goes for payslips (`/payrolls` writes),
editing staff (`PUT`/`DELETE /employees/{id}`), the branch itself (`PUT /hotels/{id}`, its images), hotel images,
deleting room images and room-amenity links, and monthly targets (`POST /reports/targets`): they used
`requireBranchManagerOrAbove`/`StaffOrAbove`, which let admin through, and now take the editor variants (folder 08
pins the branch edit and the target). Manual `/reports` rows stay admin-maintained. A room-amenity link can no
longer be moved to another room by `PUT` (`RoomAmenityMapper` ignores `room`), and its amenity must belong to the
room's branch (`RoomAmenityBranchTest`). In `AccountServiceImpl`, an admin can only lock/unlock an
account (`status`); role changes are rejected for everyone, password changes are allowed only for
the account holder, and `GET /accounts` / `DELETE /accounts/{id}` are admin-only (delete also removes
the account's notifications and device tokens, in one transaction, and refuses an ADMIN account).

**Locking an account works now.** The lock is `Account.locked` (null = not locked); the API's `status` is
`!locked` both ways (`AccountMapper`). The old `status` column was stored and never read - a locked account kept
logging in and calling everything - and every staff account was created with `status = false` because Lombok's
builder ignores the DTO's `= true`, so that column cannot tell a lock from a normal account; it is now always true and
unused. A locked account gets `ACCOUNT_LOCKED` (1026, 403) at login (after the password check), on refresh, from
`AccessGuard.currentAccount` (so an unexpired token stops working at once), from `POST /ws/ticket` and the socket
handshake; `currentAccountOrNull` treats it as anonymous. `DELETE /employees/{id}` locks the staff login (it used to outlive the employee; deleting it would orphan
`handledBy`). An admin account cannot be locked (`AccountLockTest`;
folder 08 locks cust_two, checks the token and the login, and unlocks). The catalog (`/roomTypes`, `/positions`) is still
managed by admins - and now enforced: their create/update/delete call `accessGuard.requireAdmin()`. Before, any
signed-in account, a guest included, could create, rename or delete a room type or position shared by every hotel.
`GET /accounts/{id}` is `requireSelfOrAdmin` (it used to hand any caller every account's username and role).

### Notifications, push and email

- `Notification` rows are the in-app inbox (`GET /notifications`, `GET /notifications/unread-count`,
  `PUT /notifications/{id}/read`, `PUT /notifications/read-all`). `NotificationCleanupScheduler` (03:45) deletes read
  notifications after 90 days and any after a year - nothing reports on them, and the table only ever grew. `NotificationService.notify` /
  `notifyAdmins` store them and publish a `PushRequestedEvent`; the wording lives in
  `utils/NotificationMessages` and the deep links in `utils/AppLinks`
  (`bookingapp://owner-status`, `bookingapp://owner-registrations/{id}`).
- Push goes out through the FCM HTTP v1 API (`FcmPushNotificationSender`, service-account auth via
  `google-auth-library-oauth2-http`) to the account's `DeviceToken`s, which the app registers with
  `POST /notifications/devices` and removes with `DELETE /notifications/devices?token=` before
  logout. An account keeps at most `NotificationServiceImpl.MAX_DEVICES_PER_ACCOUNT` (10) tokens, newest
  first (`DeviceTokenCapTest`): any string is accepted as a token and every push goes to all of them. Without `FIREBASE_CREDENTIALS` the sender is disabled and only the inbox works; tokens FCM
  reports as unregistered are deleted. Every message carries a `notification` block (the OS shows it
  while the app is in the background or killed - no Dart background handler needed), `android.priority:
  high` and `android.notification.channel_id = booking_app_alerts`, the high-importance channel the
  Flutter app creates in `MainActivity.kt` - keep `FcmPushNotificationSender.ANDROID_CHANNEL_ID` and the
  app in sync (`FcmPushNotificationSenderTest` pins the payload shape). Chat pushes skip accounts with an
  open socket (`ChatSessionRegistry.isOnline`); `WebSocketConfig` sets a 70 s idle timeout (the app pings
  every 25 s) so a phone that dropped off without a close frame stops counting as online.
  `POST /notifications/devices/test` (`NotificationService.sendTestPush`) pushes a test notification to
  the caller's own tokens after a delay via `CompletableFuture.delayedExecutor` straight into
  `PushNotificationListener` (no inbox row), so the app's setup screen can check delivery with the app
  swiped away (Xiaomi & co. drop it unless Autostart is on - that part is device settings, not code).
- Approve/reject publishes `OwnerReviewedEvent`; `OwnerReviewMailListener` sends the HTML result
  email through `MailServiceImpl` (Spring Mail, `MAIL_*` variables). Without `MAIL_USERNAME` the
  mail is only logged.
- Both listeners are `@Async @TransactionalEventListener(AFTER_COMMIT)` (`@EnableAsync` sits on the
  application class), so a rolled-back review never notifies anyone and SMTP/FCM latency never slows
  the request down.
- Mail clients strip custom-scheme links, so the email button points at the public
  `GET /app-links/{target}` page (built from `APP_PUBLIC_URL`), which forwards the phone to
  `bookingapp://{target}` (via `intent://` on Android Chrome). Only allowlisted targets are served.

To test mail locally, point `MAIL_HOST`/`MAIL_PORT` at a throwaway SMTP sink with
`MAIL_SMTP_AUTH=false`, `MAIL_SMTP_STARTTLS=false` and any `MAIL_USERNAME`. The first message after
startup can take ~10 s to leave (JavaMail resolves the local host name once).

### Guest ↔ hotel chat

`Conversation` (one per customer × branch, unique) and `ChatMessage`. The branch side is a shared
inbox: the chain owner, the branch manager and every `Employee` of that branch read and answer the
same thread, so unread state is two counters on the conversation (`customerUnread`,
`hotelUnread`), not per person. Access lives in `ChatServiceImpl.sideOf` — a `CUSTOMER` must own
the conversation's `Customer`; everyone else goes through `AccessGuard.requireBranchTeam`, which
refuses `ADMIN` too (chats are private; admins aren't "read everything" here). Only customers with a
`Customer` profile can open a conversation (`CUSTOMER_PROFILE_REQUIRED`, 1014).

- Sending is capped at `ChatServiceImpl.MESSAGES_PER_MINUTE` (30) per account through `RequestRateLimiter`
  (`TOO_MANY_REQUESTS`, 1023): each guest message pushes to the whole branch team and may start an AI reply.
- Sending, history and inboxes are REST (`ChatController`, `/conversations`); messages come back newest
  first and page with `beforeId`. The WebSocket at `/ws/chat` is server → client only: plain
  `TextWebSocketHandler`, no STOMP. The app first calls `POST /ws/ticket` (authenticated, admins refused) for a
  one-use ticket - 32 random bytes, 60 s, removed on first use (`ChatTicketStore`, bounded) - and opens
  `/ws/chat?ticket=`. Browsers can't set headers on a WebSocket, so the access token used to go in that URL, and
  ngrok's dashboard and the ingress log keep every URL: each chat connection left a 10 h token with a third party.
  `ChatHandshakeInterceptor` still accepts `?token=` and `Authorization` (via `CustomJwtDecoder`, so logged-out
  tokens fail) for app builds from before the ticket; `/ws/chat` is `permitAll` in `SecurityConfig` because the
  handshake authenticates itself (`BookingAppBeApplicationTests` opens a real socket with a ticket and checks the
  same URL is refused the second time).
- Every change publishes `ChatUpdatedEvent` (built inside the transaction with per-side views of the
  conversation, so the listener never touches lazy entities). `ChatEventListener` runs after commit,
  synchronously so messages hit sockets in order, sends the event to every open socket of both sides
  and pushes (FCM, `bookingapp://chat/{id}`, Android tag per conversation) only to the other side's
  accounts with no open socket. It calls `PushNotificationListener.onPushRequested` directly: an event
  published from an after-commit callback would never fire.
- `ChatSessionRegistry` keeps sockets in memory (wrapped in `ConcurrentWebSocketSessionDecorator`) —
  single-instance only.
- Deleting a branch or a customer removes their conversations and messages through DB-level
  `@OnDelete(CASCADE)` foreign keys. Message senders are a snapshot (id/name/role, no FK) so deleting
  a staff account never blocks on chat history.

### Guest reviews and the branch's answer

`Feedback` (one per booking x customer) now carries the branch's public answer: `reply`, `replyAt` and
`repliedBy` (an `Account`, `ON DELETE SET NULL` so deleting a manager never deletes the answer). Two things
were missing before and are worth knowing:

- **`FeedbackResponse` used to carry only the id**, so the app could write a review but never show one. It now
  carries the review itself (rating, comments, date, guest and branch) plus the answer; `FeedbackMapper` maps
  `booking.hotel.*` and `customer.*` explicitly, because MapStruct cannot guess them. `Account` has no display
  name, so the app shows the answer as the branch's ("Phản hồi từ <hotelName>") and `repliedBy` is only an audit
  trail.
- **Reading a branch's reviews is public** (`GET /feedbacks/hotel/{hotelId}`, paged, newest first), so it needs
  both halves like the rest of the browse surface: no guard in the service *and* an entry in
  `SecurityConfig.PUBLIC_ENDPOINT_GET`. `GET /feedbacks` (every review, any branch) stays authenticated.

`POST /feedbacks` is a guest's word about their own finished stay (`FeedbackServiceImpl.checkReview`,
`FeedbackCreateRuleTest`): the caller must be the CUSTOMER behind `customerId`, the booking must be that customer's
and `COMPLETED`, and a second review of the same stay is a 400 rather than the unique key's 500. `reviewDate` is the server's
day (Vietnam), not the request's - a review could be dated into any period of the ratings report. Before, staff or an
owner could post five stars under any guest's name and a guest could review any booking id with no stay behind it.

`PUT /feedbacks/{id}` takes `rating` as an `Integer` 1-5 (it was an unchecked `int`: left out it became 0 stars, and
999 went into the averages; `ReviewRatingRangeTest`) and is the author's only, and `DELETE /feedbacks/{id}` the author's or an admin's (moderation) -
never the branch's, which would be a hotel deleting its bad reviews (`FeedbackServiceImpl.checkAuthor`,
`FeedbackAuthorTest`). Both used to be open to any signed-in account: a competitor could rewrite five stars to one,
which also fires the low-rating alert.

**`Hotel.rating` is the average of the branch's reviews** (one decimal, 0 with none): create, update and delete of a
review call `FeedbackRepository.refreshHotelRating`, and `ApplicationInitConfig.hotelRatingRepair` recomputes every
branch with reviews on start. Nothing used to write it - a branch made in the app showed 0 stars forever, and the AI
search and comparison read it. A reply does not touch it.

`PUT /feedbacks/{id}/reply` writes the answer. The guard is taken from the review's own branch
(`requireBranchManagerEditor(hotel.getId())`, so owner/manager only - staff and admin refused), never from
anything the caller passes; a review whose booking has no branch is refused before the guard runs. Sending it
again replaces the previous answer. The guest hears about it as `REVIEW_REPLIED` with the booking's deep link -
a walk-in guest with no account simply gets nothing (`FeedbackReplyTest`).

### AI features (`ai` package)

Two features, both grounded in database data rather than model knowledge:

- **Chat receptionist** (`ChatAssistant`): the system prompt carries `HotelKnowledge.factSheet(hotelId)`
  (room types/prices, amenities, services, menu, tours as `[mã id]` lines with paused ones marked
  "TẠM NGỪNG" and each package's rooms/nights - public browse data only. A tour line quotes **today's**
  price through `TourPricing`, with the list price and the percentage beside it when the tour is on sale, and
  the child price when the tour has one: `Tour.getPrice()` is what the order is *not* charged at, so quoting it
  overcharges the guest in writing, `HotelKnowledgeTourLineTest`; the user prompt adds the guest's
  last 5 room bookings and last 5 tour orders at the branch, each as plain lines - dates in dd/MM/yyyy like the
  rest of the prompt, the rooms by number, the amounts through `HotelKnowledge.money`, and the two statuses in
  Vietnamese; a status or date the labels do not know is passed through rather than guessed, and `roomBookingLines`
  / `prompt` are pure, `ChatAssistantRoomBookingsTest`) and the rules make tour ordering two turns: look up free package rooms
  with `find_tour_rooms`, send a summary (rooms, stay, tour + room amounts) and ask for "Đồng ý", then
  call `create_tour_booking` with the room numbers, the child count and any voucher code. A code the guest
  gives is checked first with `check_voucher` -> `VoucherService.checkFor`, the overload that takes the guest
  instead of reading one off the security context, because auto-reply has no signed-in caller and the
  once-per-guest limit would otherwise read as "never used"; it reserves nothing, `place` checks the code again.
  `placeFromChat` takes a `ChatTourOrder` record carrying `children` and `voucherCode` - it used to hardcode
  0 and null, so a chat order with children or a code cost more than the same order placed in the app. The
  duplicate-order check compares the child count too, or re-confirming with a different split would silently
  return the first order at the other price. `ChatAssistant.bookTour` refuses the call unless the newest message is the
  guest's and `looksLikeConsent` matches it (accent-insensitive word list), so a model that skips the
  summary books nothing; the tool runs in both suggest and auto-reply mode. It also books **rooms** the same
  way: `create_room_booking` (room numbers from `find_available_rooms`, check-in and check-out) goes through
  `BookingService.placeRoomsFromChat`, which takes the branch and guest from the conversation (auto-reply has no
  signed-in caller), re-checks the stay and every room (exists at the branch, not MAINTENANCE, free for the whole
  range), sums `price x nights`, saves it CASH/UNPAID/PENDING with the note "Đặt qua trợ lý AI trong tin nhắn",
  returns the open booking instead of a second one for the same stay, and sends `BOOKING_CREATED` to the branch
  team (the only place that notification is used). `ChatAssistant.bookRooms` applies the same consent gate as
  tours. `looksLikeConsent` also refuses a message that is really a question ("đổi sang ngày 20 được không") -
  `QUESTION` - because a false yes would place an order the guest never agreed to (`ChatAssistantConsentTest`).
  Besides the two booking tools the model gets `find_available_rooms` (a real availability lookup, same rule as the
  hotel detail page) and `handoff_to_staff` (sets `Conversation.needsStaff` + `handoffReason`, shown
  only on the hotel side, cleared when a person on the team replies). Guest text goes inside
  `<conversation>` tags and the rules tell the model it is data, not instructions. Two entry points:
  `POST /ai/conversations/{id}/suggest-reply` (team member gets a draft and nothing is sent to the
  guest, but if the guest already agreed to a tour summary the order is placed and the draft says so) and
  auto-reply - when `Hotel.aiAutoReply` is on, `ChatEventListener` calls
  `ChatAssistant.onCustomerMessage` for every guest message; after `ai.auto-reply-delay-seconds` it
  answers only if that message is still the newest (staff didn't answer, guest didn't write again),
  via `ChatService.postAssistantReply` (sender = "Trợ lý AI", `aiGenerated`, no account, hotel
  unread left as is). Delays run on a private scheduled executor, model calls on virtual threads.
- **Natural-language search** (`AiSearchService`, public `POST /ai/search`): the fast model only turns
  the sentence into filters through a forced tool call (`set_search_filters`); matching branches and
  free rooms is plain Java. Unusable filters are dropped with a note instead of failing.

- **Natural-language tour search** (`AiTourSearch`, public `POST /ai/tours/search`): the same shape for tours.
  The fast model fills `set_tour_filters` (destinations plus the province it knows, `TravelTheme`s, price per adult,
  adults/children, tour day, nights, "kèm phòng", keywords); `TourService.publicTours()` supplies the rows and
  `AiTourSearch.score` ranks them. Place, price, head count, rooms and nights are hard conditions; themes, keywords,
  a child price, a sale and `featured` only move a tour up the list, so a wish nobody matches exactly still returns
  the closest tours. With a day named, seats are checked for real against open orders
  (`TourBookingRepository.sumGuests`, `TourBookingServiceImpl.OPEN`) and full tours are reported in `notes`.
  `filters` and `score` are pure and unit-tested (`AiTourSearchTest`).

- **Trip planner** (`AiTripPlanner`, public `POST /ai/trip-plan`): "Hạ Long 3 ngày 2 đêm, 2 người lớn 1 trẻ em,
  6 triệu, thích biển" → a day-by-day plan. Two model calls and the model decides nothing that costs money: the fast
  model fills `set_trip_request` (destination, nights, start date, head count, budget, themes), the backend finds the
  real candidates (`candidates`: active branches matching the place with a room free for the whole stay through
  `HotelKnowledge.availableRooms`, and running tours that fit - package tours are left out and counted in `notes`),
  and the assistant model only arranges them and writes the day titles (`set_trip_plan`, at most one tour a day).
  `build` then drops any hotel or tour that was not offered, cuts days past `nights + 1`, dates each day, picks the
  voucher that takes most off the tour part (`bestVoucher` + `VoucherRules.discountOf`) and sums rooms/tours/total/
  per person from the rows. `request`, `build`, `bestVoucher`, `tourAmount` and `time` are pure
  (`AiTripPlannerTest`).

- **Review digest** (`ReviewDigest`, public `GET /ai/hotels/{hotelId}/review-digest`): "Khách thường khen… /
  thường phàn nàn…" read out of that branch's own reviews (`FeedbackRepository.findByHotel`, newest 40 comments
  inside `<reviews>` tags) through a forced `set_review_digest` call. The text is cached in `HotelReviewDigest`
  (one row per branch, `hotel_id` unique, FK `ON DELETE CASCADE`) and rewritten only when the review count changes,
  so a hotel page costs no model call; the star breakdown and average are computed in `ReviewDigest.stats`, never
  asked of the model. Fewer than `MIN_REVIEWS` (4) reviews, or no API key with nothing cached, answers
  `available = false` and the app hides the card; a model failure falls back to the stored text instead of failing
  the page. `stats`, `prompt` and `split` are unit-tested (`ReviewDigestTest`).

- **Tour draft writer** (`TourDraftWriter`, `POST /ai/tours/draft`, owner/manager via
  `AccessGuard.requireBranchManagerEditor`): the only AI feature that writes rather than reads the database. From
  the few words a manager typed (name, destination, duration, departure, themes, notes) the assistant model fills
  `set_tour_draft` with the tour's long fields - description, `includes`, cancellation terms and an itinerary that
  matches the duration - and the branch's own name/address/category go in so the text fits the real place. The
  rules forbid prices and invented partners; nothing is written to a tour, the app only fills the form. `prompt`
  and `response` are pure (`TourDraftWriterTest`).

- **Report analyst** (`AiReportAnalyst`, `POST /ai/reports/ask` with exactly one of `hotelId` / `hotelChainId`):
  "Doanh thu tháng này so với tháng trước thế nào?" answered from the branch's or chain's own figures. Two model
  calls and no model arithmetic: the fast model only reads the period out of the question
  (`set_report_question`), the backend then calls the ordinary `ReportService` (`getRevenueSummary`,
  `getRevenueByTour`, `getBranchPerformanceForChain`, `getRevenueOutlook`) - so the report guards apply and the
  numbers match the report screens - and the assistant model writes the answer from `brief`, a plain-text block of
  those figures, into `set_report_answer` (answer, highlights, suggestions). The KPIs travel back with the answer so
  every claim can be checked. The brief also carries the cancellation report
  (`getCancellationRate`, added through `cancellations`): the rate alone cannot answer "vì sao khách huỷ
  nhiều?", but the lead-time buckets, who pulled out and how many cancelled close to arrival can.
  `period`, `brief`, `cancellations`, `money` and `number` are pure (`AiReportAnalystTest`); the period
  defaults to this month to date and is clamped to today and to `MAX_DAYS`.

- **Pricing advisor** (`AiPricingAdvisor`, `GET /ai/branches/{hotelId}/pricing-advice`, branch manager or above
  through the report service's guards): per room type, whether to raise, hold or lower the price. The brief is the
  branch's last `HISTORY_DAYS` (30): the revenue summary, `getRevenueByRoomType` (list price vs real ADR and
  occupancy), the weekday pattern and what is already booked for the next `OUTLOOK_DAYS`. The model answers
  `set_pricing_advice` with a direction and a percentage; `build` drops room types that do not exist, clamps the
  percentage to `MAX_PERCENT`, lists every untouched type as HOLD and works the suggested price out from the list
  price itself (nearest thousand đồng), so no figure is the model's arithmetic. Nothing changes a room's price.
  `brief`, `build`, `percent`, `action` and `suggestedPrice` are pure (`AiPricingAdvisorTest`).

- **The guest's own assistant** (`AiGuestAssistant`, `POST /ai/assistant/ask`, CUSTOMER only): "đơn sắp tới của
  tôi thế nào?", "tôi còn mã giảm giá nào?". The brief is the signed-in guest's own rows - their last 8 room
  bookings and tour orders (status, dates, rooms, amounts, voucher used), the usable vouchers and their interests -
  and the model may mention nothing else. `set_guest_answer` may offer deep links, but `build` keeps only the
  targets in `allowedTargets` (`bookings/<id>`, `tour-bookings/<id>`, `tours/<id>` of those rows), stripping a
  `bookingapp://` prefix and dropping duplicates, so a link always opens something the guest really has. It cannot
  book, cancel or pay - the rules point at the app's own screens. `brief`, `allowedTargets` and `build` are pure
  (`AiGuestAssistantTest`).

- **Chat summary** (`ChatSummarizer`, `GET /ai/conversations/{id}/summary`, branch team via
  `AccessGuard.requireBranchTeam`): a long thread in one note - what the guest came for, `openItems`, `nextSteps`
  and `urgency` (LOW/NORMAL/HIGH, anything else read as NORMAL). The prompt is only the newest `MAX_MESSAGES` (40)
  through `ChatAssistant.transcript` (extracted so every chat prompt shows the thread the same way, guest words
  inside `<conversation>` tags), with no prices or policies to invent from. `waitingOnHotel` is worked out from who
  wrote last, and `needsStaff`/`handoffReason` come from the conversation row - never from the model. `transcript`,
  `build` and `urgency` are pure (`ChatSummarizerTest`).

- **Review themes of a chain** (`AiReviewThemes`, `GET /ai/chains/{hotelChainId}/review-themes?from=&to=`, chain
  owner): the owner's version of the review digest - what guests keep talking about across the chain (cleanliness,
  staff, location, noise…) with a GOOD/MIXED/BAD reading and which branches raised it. The prompt groups the
  period's comments under their branch (`MAX_COMMENTS` 80 in total, 20 per branch so one busy branch cannot crowd
  the others out) and lists the chain's real branch names; `build` keeps only names that match one of them, drops a
  repeated topic and reads an unknown sentiment as MIXED. Reviews and averages per branch are computed in
  `byBranch`. Fewer than `MIN_COMMENTS` (6) commented reviews answers with no themes and a note. `byBranch`,
  `prompt`, `build` and `sentiment` are pure (`AiReviewThemesTest`).

- **Content audit** (`AiContentAudit`, `GET /ai/branches/{hotelId}/content-audit`, branch manager or above): how
  ready a branch's page is to sell. The eleven checks (description long enough, photos, amenities, services, rooms
  with a photo and a price, tours with a destination / itinerary / photo, dishes priced) and the `score` (share of
  checks passed) are counted here from the branch's own rows, so the endpoint still answers without an API key -
  only the advice is missing then. The model is told the results and writes `set_content_audit`; `build` drops
  advice pointing at a check that passed, does not exist, or repeats one. A section with no rows (a branch selling
  no tours) passes rather than nagging. `checks`, `score`, `prompt`, `build` and `priority` are pure
  (`AiContentAuditTest`).

- **Daily brief** (`AiDailyBrief`, `GET /ai/branches/{hotelId}/daily-brief`, branch manager or above): "việc hôm
  nay" - arrivals and departures of the day, orders still waiting to be confirmed (URGENT once one has waited over
  `STALE_PENDING_HOURS`), tours leaving today and tomorrow with their head count, unread chat and handed-off threads,
  reviews of `LOW_RATING` stars or fewer in the last `REVIEW_DAYS`, money uncollected (URGENT past
  `RECEIVABLE_OVERDUE_DAYS`), rooms in maintenance, and the month's target measured against the calendar rather than
  against 100 (`TARGET_GAP_POINTS`). Every signal and its URGENT/WATCH/QUIET level is counted in `signals`, so the
  endpoint still answers without an API key; the model only orders them and writes a line each, and `build` drops a
  task pointing at a QUIET signal, a repeated one or a key nobody counted. `getTargetProgress` and `getReceivables`
  come from `ReportService`, so the brief can never disagree with the report screens. `signals`, `targetSignal`,
  `prompt` and `build` are pure (`AiDailyBriefTest`).

- **Branch Q&A** (`AiHotelQa`, public `POST /ai/hotels/{hotelId}/ask`): a visitor reading a branch's page asks a
  question and is answered from `HotelKnowledge.factSheet` alone - no login, no conversation, nothing written.
  The rules make the model set `answered = false` for anything the branch never published (check-in time, refunds,
  promotions - the fact sheet itself ends with that list), and `build` then drops every link, so the app offers to
  ask the branch instead of showing a guess; an empty answer counts as not knowing. Links survive only when they
  point at one of this branch's own tours (`allowedTargets`) - `tours/<id>` is the only target the app's
  `AppLink.parse` understands, so anything else would open nothing. The question goes inside `<question>` tags as
  data. Public like `/ai/search`, so it needs both halves: no guard and an entry in
  `SecurityConfig.PUBLIC_ENDPOINT_POST` (`/ai/hotels/*/ask`). `allowedTargets`, `prompt` and `build` are pure
  (`AiHotelQaTest`).

- **Review reply draft** (`AiReviewReply`, `POST /ai/feedbacks/{feedbackId}/reply-draft`, owner or branch
  manager): the blank box is why answering reviews gets put off, so the manager gets a draft to edit. It takes
  the same guard as publishing (`requireBranchManagerEditor` on the review's own branch) and publishes nothing -
  `PUT /feedbacks/{id}/reply` is still the only writer. The prompt is only the stars, the branch's name and the
  guest's words inside `<review>` tags; no prices and no policies are shown, and the rules forbid the one thing
  a model would otherwise invent here - a refund, a discount, a free night or a policy nobody wrote down. Three
  stars or fewer (`LOW_RATING`) is framed as a complaint to acknowledge rather than thanks; a review with stars
  but no comment says so instead of getting an empty `<review>` block to imagine from. `build` drops repeated
  points, keeps at most three, and carries any existing answer back as `currentReply` with a note that sending a
  new one replaces it; a response with no draft counts as a model failure. `prompt`, `low` and `build` are pure
  (`AiReviewReplyTest`).

- **Branch comparison** (`AiHotelCompare`, public `POST /ai/hotels/compare`): two to four branches side by
  side - the question a star rating never answers. Every figure in the table is counted here from the branches'
  own rows (price range from the real room prices, the largest room's capacity, how many rooms / amenities /
  services / tours, and reviews with their real average through `ReviewDigest.stats`, not `Hotel.rating`), so
  the comparison holds even when the model does not. The model writes only prose: one `fit_for` line per branch,
  the differences, and a verdict. `ids` keeps the guest's order, drops duplicates and refuses fewer than
  `MIN_HOTELS` or more than `MAX_HOTELS`; `build` keeps a `fit_for` only for a branch that was asked for, drops a
  second line for the same branch and caps the differences at four. A branch with no priced room, or no review,
  says so in the prompt instead of showing a zero. Public, so it needs both halves like `/ai/search`: no guard
  and an entry in `SecurityConfig.PUBLIC_ENDPOINT_POST`. `ids`, `prompt` and `build` are pure
  (`AiHotelCompareTest`).

- **Promotion advisor** (`AiPromotionAdvisor`, `GET /ai/chains/{hotelChainId}/promotion-advice`, chain owner
  through the report service's guards): which discount campaigns the chain's own figures justify - the weekdays
  that stay empty, the branches falling behind, the tours nobody books, and how much of the next
  `OUTLOOK_DAYS` is already on the books. The brief also lists the vouchers running today
  (`isRunning`/`label`), so the model is told not to propose a duplicate. Nothing is created: the owner writes
  the voucher on the voucher screen, so a model mistake costs nobody money. The model never supplies a figure
  that matters - `build` clamps the percentage to 5-`MAX_PERCENT`, turns the horizon into 7/14/30 days and dates
  the campaign itself, works the suggested minimum order out from the period's own ADR (`minOrder`, nearest ten
  thousand đồng), drops a BRANCH campaign naming a branch outside the chain and a tour that does not exist, and
  says so in `notes` when it dropped something or when there is nothing to discount. `isRunning`, `label`,
  `brief`, `build`, `percent`, `horizon` and `minOrder` are pure (`AiPromotionAdvisorTest`).

- **Page translation** (`AiTranslator`, public `POST /ai/hotels/{hotelId}/translate`): a branch's own published
  text in one of the languages in `LANGUAGES` (an unknown code is a 400, not a guess). The model translates and
  nothing else: `items` builds the list from the branch's rows - description, amenity and service names, service
  descriptions, dish names, tour names and descriptions - each with a key, blank text left out, one item cut at
  `MAX_ITEM_CHARS` and the list at `MAX_ITEMS`. `build` fills in a translation only for a key that was sent, so
  the page can never grow a dish or an amenity the branch does not have; a key the model skipped keeps
  `translated = null` and the app shows the original, which is better than an invented translation. Both counts
  are reported in `notes`. The items are named as data the model must translate rather than obey. Nothing is
  written to the branch. Public, so no guard plus an entry in `SecurityConfig.PUBLIC_ENDPOINT_POST`.
  `language`, `items`, `prompt` and `build` are pure (`AiTranslatorTest`).
  `GET /ai/status` hands the app `LANGUAGES` (the one reason that map is public), so the app never keeps a
  copy of the list to go stale.

- **Description writer** (`AiDescriptionWriter`, `POST /ai/descriptions/draft`, owner or branch manager): a
  draft description for one room, dish or service - what makes the `AiContentAudit` findings a minute's work
  instead of an evening's. `kind` is ROOM / DISH / SERVICE (anything else is a 400) and the row is loaded here,
  so the facts are the row's own: a room's type, capacity and real amenities, a dish's category and whether it
  is on, a service's name. The guard is the row's branch, the same one that may edit it. Prices are deliberately
  not in the prompt - the rules forbid writing about them and the app shows the real one beside the text - and
  the manager's hint goes in `<notes>` tags as a hint, cut at `MAX_NOTES_CHARS`. Nothing is saved; the ordinary
  update request for that row is still the only writer, and `currentDescription` comes back so the app can warn
  before replacing. `kind`, `roomFacts`, `dishFacts`, `serviceFacts`, `prompt` and `build` are pure
  (`AiDescriptionWriterTest`).

`AiClient` is the single outbound call. Services always speak the Anthropic Messages shape
(system blocks, `tool_use`/`tool_result`); for `AI_PROVIDER=gemini` (auto-selected when only
`GEMINI_API_KEY` is set - the free default) or `openai` (Groq, OpenRouter, Ollama via `AI_BASE_URL`),
`OpenAiCompat` translates to/from Chat Completions. It carries the model's tool-calling assistant turn
through verbatim in a private `_openai_raw` block because Gemini 3 rejects a follow-up turn without
its thought signatures. A provider 5xx is retried twice on the same model, and so is a **read timeout**: a model too busy to answer
within `AI_TIMEOUT_SECONDS` is the same problem as one answering 503, and it ends as `AI_OVERLOADED` so the
fallback chain runs (it used to end as `AI_UNAVAILABLE`, which stops at the first model and tells the guest the
assistant is off while the other two sit unused). Spring buries the socket timeout several layers deep and
reports it as "Error while extracting response ... content type [application/octet-stream]", naming neither the
timeout nor the model - `timedOut`/`rootCause` walk the cause chain, cycle-safe (`AiClientTimeoutTest`). A model
still overloaded (`AI_OVERLOADED`, 1017) or out of quota (`AI_QUOTA_EXCEEDED`, 1018 - quotas are per model) makes
`AiClient.withModelFallback` rerun the *whole* generation on the next model of the chain
(`gemini-3.8-flash > gemini-3.5-flash > gemini-2.5-flash`, search `gemini-3.5-flash-lite >
gemini-2.5-flash-lite`; override with `AI_*_FALLBACK_MODELS`). Never switch models mid tool loop:
signatures don't carry over. No key → `isEnabled()` false, `GET /ai/status` says so, endpoints throw
`AI_UNAVAILABLE` (1015, 503). `AiRateLimiter` caps calls per account/IP (`AI_RATE_LIMITED`, 1016, 429); it is a
thin wrapper over `security/RequestRateLimiter`, the shared sliding window whose map is bounded (`MAX_KEYS`; when
still full after dropping idle keys, a *new* key is refused) - the old limiter kept every key forever, and every
client address was a new key. To test without a key, point `AI_BASE_URL` at a local stub that serves `/chat/completions`
(or `/v1/messages` for anthropic); there is no real-model test in the repo.

### Payments

VNPay sandbox integration (`VNPayConfig`, `VNPayUtil`, `PaymentServiceImpl`,
`PaymentController#vn-pay-callback`). Bookings carry a `PaymentStatus`; the scheduler above expires
bookings left in a pending-payment state past their window.

The payment state is tied to the method by `BookingServiceImpl.applyPaymentMethod`: `VN_PAY` →
`PENDING` with a 15-minute `paymentExpireAt`, `CASH`/`BANK_TRANSFER` → `UNPAID` with no deadline.
Create, `PUT /bookings/{id}/payment-method` (the booking's customer or the branch team, admin refused;
`PAYMENT_METHOD_LOCKED` 1019 once paid, completed or cancelled; re-sending the current method is a
no-op so a running VNPay window is not restarted) and a method change through `PUT /bookings/{id}`
all go through it - never set `paymentMethod` alone. `PUT /bookings/{id}` refuses a different method on a PAID booking with the same 1019
(`checkPaidMethodKept`) - the edit screen used to relabel a VNPay-paid booking as cash. A successful VNPay callback uses
`markPaidByVnPay`, which also stamps the method back to `VN_PAY`, because a guest can switch to cash
after opening the VNPay page and still finish paying there.

### Multipart / file uploads

Endpoints that accept images (e.g. `HotelController#create`, `#uploadImages`) use
`consumes = MULTIPART_FORM_DATA_VALUE` with the JSON payload as a `@RequestPart("data")` alongside
a `@RequestPart("files") List<MultipartFile>`. `FileStorageService` writes to `file.upload-dir`
(`uploads/`, mounted as a Docker volume in `docker-compose.yml`).

`FileStorageServiceImpl` **ignores the client's file name entirely**: the stored name is a random UUID and the
extension comes from the file's own first bytes (JPEG, PNG, WEBP, GIF - anything else is `INVALID_IMAGE`, 1022),
and the resolved path is checked to stay inside `hotels/`. The old `<millis>_<client name>` let a name with
`../` write anywhere the process could (`/app/uploads/hotels/<millis>_../../../../app/evil.jsp` resolves to
`/app/app/evil.jsp`), and an uploaded .html/.svg was served from the API's own origin - both reachable by any
owner or manager account (`FileStorageServiceImplTest`). Every `pathImage` in a request DTO matches `dto/request/ImagePath.PATTERN`: blank (clears the photo), a stored
`/uploads/...` file or an http(s) URL up to 2000 characters (`ImagePathTest`) - any string was accepted, a
`javascript:`/`file:` URL or a `data:` URI megabytes long that every list response then carried.

### Database

MySQL 8.4; `spring.jpa.hibernate.ddl-auto=update` by default (no migration tool — schema evolves
via entity changes on boot). `src/main/resources/static/booking_db.sql` is a reference dump of the
schema/seed data, not an executed migration.

### A recurring bug shape to watch for

Several `*ServiceImpl.create()` methods historically called `mapper.toEntity(req)` and saved
directly, trusting MapStruct to turn a `*Id` field (e.g. `hotelId`) on the request DTO into the
matching `@ManyToOne` field (e.g. `hotel`) on the entity — MapStruct doesn't do that automatically
(different property names, `Long` → entity isn't an auto-conversion), so the association silently
stayed `null` and saving failed a NOT NULL/FK constraint (or, for nullable FKs, just silently lost
the association). Fixed instances: `Hotel.account`/`.hotelChain`, `Payroll.employee`,
`HotelImage.hotel`, `RoomImage.room`, `Feedback.booking`/`.customer`, `Report.hotel` — each now
resolves the referenced entity from its repository and sets it manually before save. If you add a
new `create()` that takes a `*Id` field, check whether the mapper actually wires it up (look for an
explicit `@Mapping(source=..., target=...)` or manual `entity.setX(...)` in the service) rather than
assuming it does.

### `hotels.status` is stored by position

`Hotel.status` is the one enum column without `@Enumerated(STRING)`: `hotels.status` holds 0/1/2 (a `tinyint` with
a CHECK), every other enum column holds the name. Reordering `HotelStatus`, or inserting a value anywhere but at
the end, silently changes the status of every hotel in every database - no error. Switching to `STRING` is a data
migration in each database first (ddl-auto=update will not convert the column). `HotelStatusOrderTest` pins both
the order and the mapping, so either change fails the build with that explanation. Seed SQL must insert `0`, not
`'AVAILABLE'`.

### Walk-in guests

`Customer.account` is **optional**. A guest who books at the front desk gets a profile with just
name/phone and no login account (`POST /customers` with no `accountId`, staff-or-above only via
`AccessGuard.requireStaffOrAbove()`); staff then books for them with the returned `customerId`
through the normal `POST /bookings`. `Booking.handledBy` records the staff/manager account that took
the booking (null for customer self-service) and is what the staff-performance report groups by.
If that guest later self-registers, `POST /customers/link-by-phone` attaches their new account to
the *same* `Customer` row (matched on phone **and** the name given at the desk - accents, case and spacing aside,
`CustomerServiceImpl.sameName`; unlinked rows only) instead of creating a duplicate. The phone alone used to hand
the profile and every stay on it to whoever typed the number in; a wrong name answers 404 like an unknown number,
so the endpoint never says which numbers are on file, and an old app build without `fullName` simply falls through
to creating a new profile (`CustomerLinkNameTest`); misses are capped at `FAILED_CLAIMS_PER_HOUR` (5) per account
(`WalkInClaimThrottleTest`) so a known phone number does not allow guessing names;
`GET /customers/search?phoneNumber=` is the front-desk lookup that stops duplicates in the first
place.

`GET`/`PUT`/`DELETE /customers/{id}` used to carry **no access check**: any signed-in account - a guest who had just
signed up - could read every guest's name and phone by counting ids, change them, or delete the guest (and their
bookings and chats by cascade). `CustomerServiceImpl.checkCustomerAccess`: a guest reaches only their own profile;
the branch side reads any (it can already search by phone) and edits them - the app's branch guest screen does - an
admin reads but does not edit; delete is admin only (the app never calls it). Folder 08 of the Postman suite
pins the three refusals (`CustomerAccessTest`). `POST /customers` with an `accountId` is for the caller's own
CUSTOMER account and only once (`checkProfileOwner`, `CustomerProfileOwnerTest`): admin could attach a profile to
any account, and a second profile for the same account broke every `findByAccount_Id` with a 500.

### Reports

Two families, both in `ReportController`/`ReportServiceImpl`, each with a branch-level
(`requireBranchManagerOrAbove`) and a chain-level `/reports/chain/...` (`requireChainOwner`) variant:
revenue (by date/month/year/week, pre-existing) and the detailed set — `occupancy`,
`occupancy/daily`, `revenue-by-room-type`, `revenue-by-service`, `top-customers`,
`staff-performance`, `cancellation-rate`, plus `export` returning a multi-sheet `.xlsx`
(`ExcelReportServiceImpl`, Apache POI). Two things worth knowing about the numbers:

- **Room revenue is derived, not stored.** `BookingRoom` has no price column and `Booking.totalAmount`
  is a single client-supplied figure, so revenue by room type / by room takes each completed
  booking's room part (`totalAmount` − its `BookingService.total` lines) and shares it among the
  booking's rooms by today's `room.price × nights` (`RevenueFigures.roomRevenue`) - a later price
  change only shifts the split, never the amount. Service revenue *is* stored (`BookingService.total`,
  set from `service.unitPrice × quantity` at booking time).
- **Occupancy and room-night maths happen in Java**, not SQL (`BookedRoomNightRow` +
  `ReportServiceImpl.nightsWithin`), to avoid DB-specific date arithmetic. `occupancy/daily` is
  capped at 92 days (`MAX_DAILY_RANGE`).
- **`/reports/summary` is the only revenue figure that includes tours.** It fetches plain rows
  (`CompletedBookingRow`, `TourSaleRow`, `BookedRoomNightRow`) for the period and the period
  `RevenueFigures.previousPeriod` picks (calendar-aligned: month-to-date/whole month vs the previous
  month, multi-month ranges from 1 January vs last year; otherwise as many days just before), and
  `RevenueFigures` (pure, unit-tested in `RevenueFiguresTest`) does the sums:
  room revenue = booking totals − service lines, tours add `tourAmount` only (the package rooms are
  their own `Booking` and earn at checkout), ADR/RevPAR in whole đồng, growth `null` when the
  previous period was 0. Its `from`/`to` are inclusive (single day allowed), unlike `occupancy`.
  The older time-series endpoints stay booking-only so existing clients' numbers don't move.
  `/reports/revenue-by-tour` reuses the same `TourSaleRow`s via `RevenueFigures.byTour` (grouped by
  tour id, or by the kept name once the tour was deleted).
  `/reports/chain/branches` runs the same per-period rows once per branch (current + previous), then
  `RevenueFigures.rankBranches` fills each branch's share of the chain total and sorts by revenue.
- **`/reports/outlook` looks forward from `LocalDate.now()`** (`days` 1–90): open = PENDING/CONFIRMED
  bookings (`findOpen`, check-out ≤ window end — earlier check-outs are reported as overdue) and tour
  orders (`findUpcoming`), on the same days the revenue reports will count them once completed.
  `outstanding*` is every COMPLETED booking not marked PAID (`completeBooking` never touches the
  payment status, so this is the front desk's to-collect list).
- The `.xlsx` exports reuse the same service methods (so the same guards): "KPI so với kỳ trước",
  "Thanh toán & kênh bán", "Doanh thu theo tour", and for chains "So sánh cơ sở" right after the KPIs.
  `ExcelReportServiceImplTest` mocks `ReportService` and reads the workbook back.
- **Summary extras.** Each `RevenuePeriodDTO` also carries average stay / lead time (from
  `CompletedBookingRow` dates and `Booking.onCreate`), cancelled revenue, and profit after payroll:
  `PayrollRepository.findCosts` (APPROVED/PAID payslips of branch employees - managers have none; one payslip per
  employee per calendar month, `PayrollOnePerMonthTest`, or the month's cost doubled; a PAID slip's amount, month and
  status no longer change, `PaidPayslipTest`) spread
  per day of each payslip's month by `RevenueFigures.payrollCost`. `byCustomerType` (NEW/RETURNING) is
  set by `revenueSummary` after `RevenueFigures.summary`, from `findCustomerIdsBefore(from)`.
- **Per-room, weekday, staff, top customers** all merge plain rows in `RevenueFigures` (`rooms`,
  `weekdays`, `staff`, `topCustomers`). The JPQL projections that grew extra fields
  (`StaffPerformanceDTO`, `TopCustomerDTO`, `ReceivableDTO`) keep an explicit constructor matching the
  query's arguments - adding a field to them must not break that constructor.
- **Outlook occupancy.** `revenueOutlook` adds the rooms booked per night and the window's on-the-books
  occupancy with `RevenueFigures.occupancyOnTheBooks`, fed by the occupancy report's own query
  (`findBookedRoomNights`: any booking not cancelled), and the same nights a year earlier for `lastYearOccupancy`
  (null when nothing was booked then). `targetProgress` reuses `RevenueFigures.outlook`
  without it.
- **Cancellation lead time.** `Booking.canceledAt`/`canceledBy` are set by `cancelBooking` and by a tour
  cancel that frees its rooms (copying the tour's side). `RevenueFigures.cancellationLeadTimes` buckets
  `findCanceled` rows by days before check-in and falls back to `onUpdate` for rows cancelled before the
  columns existed (those have no side). Any new place that cancels a booking must set both.
- **Room types** come from `RevenueFigures.roomTypes`: `RoomRepository.countByRoomType` (rooms + average list
  price) so unsold types are listed, completed stays for revenue/ADR, `findBookedRoomNights` for occupancy.
  `PeriodRows` gained `bookingsWithServices` (service attach rate); its old 12-argument constructor stays for
  the tests and passes 0.
- **Guest reports** (`/reports/guest-origins`, `/reports/ratings`) are computed by `GuestFigures`
  (`GuestFiguresTest`); hometown is free text, grouped after trimming and lower-casing. Ratings use
  `Feedback.reviewDate`, and the branch comparison adds each branch's reviews and average.
- **More report pieces** (all pure helpers in `RevenueFigures` unless noted): trend buckets carry
  `payrollCost`/`grossProfit` (`withPayroll`); the summary adds `byPaymentTiming` from `paidAt`
  (`paymentTiming`) and `uniqueGuests`/`revenuePerGuest`; `/reports/collections` (`collections`, cash basis by
  `paidAt`, max 92 days); `/reports/booking-hours` (`OrderHours`, weekday x hour of `onCreate`); tours get
  departures/seats/fill rate from `Tour.maxGuests`. `RevenueByTourDTO` and `TrendBucketDTO` keep their old
  constructors for the callers that build them positionally.
- **Low reviews** (`FeedbackServiceImpl.alertIfLow`): a review created at, or lowered to, 2 stars or fewer sends
  `LOW_RATING_REVIEW` to the chain owner and branch manager - once, not on later edits of a low review.
- **AI assistant report** (`/reports/ai-assistant`) is computed by `ChatFigures` (unit-tested in
  `ChatFiguresTest`) from `ChatMessageRepository.findForReport` - messages written in the period, thread by
  thread. A reply's wait runs from the first guest message still unanswered; the assistant's messages are
  `aiGenerated` HOTEL messages. Tour orders "placed by AI" are counted by `onCreate`, while AI tour revenue
  stays on the revenue reports' basis (completed, by tour date). `waitingForStaff` is the live `needsStaff`
  count, not period-bound.
- **Monthly targets** (`RevenueTarget`, unique per branch+month, `month` = first day). Progress is
  computed on read (`targetProgress`: revenue so far + `RevenueFigures.outlook` for the rest of the
  month). `RevenueTargetScheduler` (08:00) calls `sendRevenueTargetAlerts`, which has **no access
  check** - it is only reachable from the scheduler and from `runRevenueTargetAlertsNow` (admin);
  don't map it to an endpoint directly. The `reachedNotified`/`atRiskNotified` flags reset when the
  amount changes. `WeeklyReportScheduler` (Monday 08:00) → `sendWeeklyDigests` follows the same
  pattern (admin twin: `POST /reports/weekly-digest`); it compares Monday-Sunday with the previous
  week explicitly instead of `previousPeriod`, whose month rule would kick in for a week starting on
  the 1st. Both jobs notify every approved chain in the DB - the shared local DB included, so don't
  call the admin endpoints from automated runs against it.

### Public browsing

`SecurityConfig.PUBLIC_ENDPOINT_GET` allowlists the anonymous browse surface (`/hotels`,
`/hotels/detail/{id}`, `/hotels/category`, `/hotels/search`, `/rooms`, `/rooms/{id}`,
`/rooms/available`, `/amenities/hotel/{hotelId}`, `/amenities/room`, `/services`, `/dishes`,
`/dishes/{id}`, `/tours`, `/tours/{id}`) so a visitor can
browse without logging in; everything that writes or is account-scoped still needs a token. The
matching service methods intentionally carry no `AccessGuard` call — if you add a new browse
endpoint, it needs both halves (no guard *and* an allowlist entry) or it will 401 anonymously.

### Testing the whole API

`postman/booking_app.postman_collection.json` is the authoritative end-to-end suite (10 folders)
and runs top-to-bottom in Postman's Collection Runner, chaining tokens/ids through collection
variables and finishing with a cleanup folder so it can be re-run back-to-back. It covers every
controller plus the authorization-negative cases (staff can't delete, cross-tenant reads rejected,
customer can't book for someone else, pending owners locked out, admin is review-only) and the
owner registration → reject → resubmit → approve flow, and the chat REST flow (customer ↔ staff,
cross-tenant and admin refusals). Folder 08 also pins the Internet-facing surface: `/version` and the two
probes are public (readiness shows no details), `/actuator/env` is not exposed, a missing `/uploads/...` is a 404
rather than a 500, and `POST /ws/ticket` is 401 anonymous / 403 for admin / a 43-character ticket for a customer.
The login throttle is deliberately **not** in the suite: proving it takes failed logins, which count against the
runner's address (20 per 15 min), so a few back-to-back runs would lock Postman out of every login, admin included
- it is covered by `LoginThrottleTest`. The `/ws/chat` socket can't run in the Collection Runner — test it with a
Postman WebSocket request or a script (`BookingAppBeApplicationTests` opens a real one). Keep it in sync when
adding endpoints.

`scripts/run-postman.ps1` runs the whole collection with newman (pinned `newman@6.2.1` through `npx`) against
`-BaseUrl` (default `http://localhost:8080/booking-app/api/v1`), optionally one `-Folder`, and writes
`target/postman-junit.xml`. It needs a backend seeded with `ADMIN_INITIAL_PASSWORD=admin123`; the AI tests also need a
model key. It is not in CI for that reason: without a key the AI tests would keep the job red.
