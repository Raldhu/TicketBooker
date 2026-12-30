# TicketBooker: Reference

Details for developers: release builds, test data, server settings, venue files, how the parts work, the API and the database. To install and use the app, see the [README](../README.md). For a plain-language explanation of the whole project and every file, see the [Project Guide](PROJECT_GUIDE.md).

## Contents
1. [Release build](#release-build)
2. [Test data cheat sheet](#test-data-cheat-sheet): test cards, users, settings, events, venue files
3. [How it works](#how-it-works)
4. [REST and WebSocket API](#rest-and-websocket-api)
5. [Database](#database)
6. [Not production-ready yet](#not-production-ready-yet)

---

## Release build

1. Create a signing key once. **Back it up with its password**: phones only accept updates signed with the same key.
   ```bash
   keytool -genkeypair -v -keystore release.jks -alias ticketbooker -keyalg RSA -keysize 2048 -validity 10000
   ```
2. Create `keystore.properties` in the project root (git ignores both files):
   ```properties
   storeFile=release.jks
   storePassword=...
   keyAlias=ticketbooker
   keyPassword=...
   ```
3. Google sign-in only accepts known signing keys. Run `keytool -list -v -keystore release.jks`, add the SHA-1 in the Firebase console (Project settings → your app → Add fingerprint), and download `app/google-services.json` again.
4. `./gradlew :app:assembleRelease` makes `app/build/outputs/apk/release/app-release.apk`. Send it to any phone with Android 7 or later. A phone that has the debug app must uninstall it first, because the signing key differs.
5. To publish it, create a [new GitHub release](https://github.com/Raldhu/TicketBooker/releases/new) with a tag such as `v1.0` and attach the APK. Raise `versionCode` and `versionName` in `app/build.gradle.kts` before each later release, and update the download link in [Install the app](../README.md#1-install-the-app-on-your-phone).

---

## Test data cheat sheet

### Test cards

Any **future** expiry date (e.g. `12/30`) and any **3-digit security code** (4 digits for Amex) work. In checkout you can tap a card in the list to fill the form.

| Card number | Brand | What happens |
|---|---|---|
| `4242 4242 4242 4242` | Visa | Payment succeeds |
| `5555 5555 5555 4444` | Mastercard | Payment succeeds |
| `4000 0000 0000 3220` | Visa | Asks you to verify the payment (like 3-D Secure). **Approve payment** books the seats; **Fail verification** declines it |
| `4000 0000 0000 0002` | Visa | Declined: "Your card was declined" |
| `4000 0000 0000 9995` | Visa | Declined: "Your card has insufficient funds" |

What the phone refuses before anything is sent:

| You type | Message |
|---|---|
| Fewer than 12 digits | Enter the full card number |
| A number failing the Luhn check (e.g. `4242 4242 4242 4241`) | That card number isn't valid |
| A valid real card (e.g. `4111 1111 1111 1111`) | Test mode: use one of the test cards… Real cards are never charged |
| A past expiry (e.g. `01/20`) | This card has expired |
| Month 13 or a malformed date | Enter the expiry as MM/YY |
| A wrong-length security code | Enter the 3-digit security code |

**Card tokens.** The phone never sends a card number. It sends a token like `tok_test_approve_visa_4242`. The pattern is `tok_test_<outcome>_<brand>_<last4>`, with outcome one of `approve`, `authenticate`, `decline`, `insufficient_funds`. When testing the server with `curl` you can send these tokens directly. Any other token is declined.

### Payment situations you can try

| Do this | Result |
|---|---|
| Pay with a declined card, then a good one | First fails, seats stay held, second books |
| Open checkout and wait for the hold timer to run out | Checkout closes: "hold expired… You weren't charged" |
| Start checkout, add a seat from another device, then pay | Refused: "Your seats changed during checkout". Start checkout again for the new total |
| Send the same payment request twice | Same booking returned, never charged twice (even after a server restart) |
| Pay someone else's payment (another `X-User-Id`) | 403 NOT_YOURS |

### Users

**Sign-in.** The app signs in through Firebase Authentication, with Google or with an email and password (sign-up page and password reset; an email account can only sign in after its confirmation link is clicked, and the server refuses unconfirmed ones) and sends `Authorization: Bearer <Firebase ID token>` on every request. The server checks each token's signature against Google's public keys, and its project (`FIREBASE_PROJECT_ID`) and expiry; no service account or secret is needed. On first sign-in, tickets bought on that phone before login move to the account (`POST /me/claim-device`). `GET /me` tells the app who you are and whether you're gate staff (`STAFF_EMAILS`).

**Development mode.** When no Firebase project is set (no `app/google-services.json`), the server trusts the `X-User-Id` header instead, so `curl` works with any name, e.g. `-H "X-User-Id: alice"`. The tests use this mode. Never expose a development-mode server.

### Server settings (environment variables)

| Variable | Default | Meaning |
|---|---|---|
| `PORT` | `8080` | Port |
| `DB_PATH` | `data/bookings.db` (scripts use `server/data/bookings.db`) | SQLite file |
| `HOLD_TTL_SECONDS` | `120` | How long a basket is held |
| `SIMULATE_CROWD` | `true` | Fake other buyers holding and buying random seats, so the map moves. Set `false` for repeatable testing |
| `FIREBASE_PROJECT_ID` | read from `app/google-services.json` | Turns on real sign-in; empty means development mode |
| `STAFF_EMAILS` | (none) | Comma-separated emails allowed to use the gate scanner |
| `TICKET_SIGNING_KEY` | (from `server/data/ticket-signing.key`) | Hex key that signs ticket codes; created on first start if missing. Keep it secret |
| `WEB_DIR` | (none) | The built website (`web/dist`) to serve next to the API. The Docker image sets it. |
| `REQUIRE_SIGN_IN` | false | `true`: don't start in development mode. The Docker image sets it, because that's what goes on the internet. |

Example: `HOLD_TTL_SECONDS=20 SIMULATE_CROWD=false ./scripts/start-server.sh` makes expiry easy to test.

### Limits and rules

- At most **6 seats** per basket (`MAX_SEATS_PER_HOLD`); a 7th gives 422 TOO_MANY_SEATS.
- One basket per user per event. Adding seats keeps the original deadline.
- Holding is all-or-nothing: if any seat is taken, none are held (409 SEAT_UNAVAILABLE lists which).
- "Find N together" picks N adjacent seats in one row, preferring the middle of the row and rows about a third of the way up.

### Events and venues

| Event ID | Venue | Source |
|---|---|---|
| `ev-wembley` | Wembley Stadium (8 stands from OpenStreetMap + 8 generated corner stands) | Imported from OpenStreetMap, relation 12942436 |
| `ev-eden-gardens` | Eden Gardens, cricket (48 blocks in two tiers) | Imported from OpenStreetMap, way 102784449 |
| `ev-wankhede` | Wankhede Stadium, cricket (24 blocks in one tier) | Imported from OpenStreetMap, way 402022935 |
| 3 demo events | Generated placeholder stadium | Built in code (`DemoData`) |

### Example `curl` session

```bash
B=http://localhost:8080; U="X-User-Id: alice"; J="Content-Type: application/json"
curl -s $B/events
curl -s -XPOST $B/events/ev-wembley/holds -H "$U" -H "$J" -d '{"seatIds":["west-stand-lower-R3-S1"]}'   # -> hold id H-…
curl -s -XPOST $B/holds/H-5/payments -H "$U"                                                         # -> payment id pay-…
curl -s -XPOST $B/payments/pay-6/confirm -H "$U" -H "$J" -d '{"cardToken":"tok_test_approve_visa_4242"}'
curl -s $B/me/tickets -H "$U"
```

Seat IDs look like `<standId>-R<row>-S<seat>`, e.g. `north-stand-lower-R7-S62`.

### Importing another stadium from OpenStreetMap

```bash
./scripts/import-osm-stadium.sh --name "Camp Nou"         # search by name
./scripts/import-osm-stadium.sh --osm relation/12942436   # by OSM id
./scripts/import-osm-stadium.sh --at 51.556,-0.2796       # by coordinates
```

Other options: `--id`, `--display-name`, `--max-rows`, `--out`, `--save-raw`, `--from-raw`, `--pitch`, `--force true`, `--debug true`. The result goes to `shared/src/main/resources/venues/<id>.json` and is added to `index.json`. OpenStreetMap data is under the ODbL licence: keep the attribution the importer writes (the app shows it).

The importer stops, and writes nothing, when it can't tell which mapped field belongs to the stadium (it lists them; pick one with `--pitch way/<id>`) or when the ground isn't for football or cricket, which is all the 3D view can draw. `--force true` imports such a ground anyway, with a football pitch.

### Cricket grounds

The importer recognises cricket grounds by itself. In the venue file they have an oval `field` and a `ring` of curved stands placed by compass direction (0 = north, 90 = east, clockwise), instead of `stands`:

```json
"field": { "sport": "CRICKET", "eastWest": 144, "northSouth": 143, "pitchDegrees": 0 },
"ring": [
  { "id": "pavilion-lower", "name": "Pavilion · Lower", "tier": 0, "fromDegrees": 340, "toDegrees": 20,
    "rows": 18, "startDepth": 5, "startHeight": 2.2, "price": 110, "blocks": 0 }
]
```

- `eastWest` and `northSouth`: metres from boundary to boundary. `pitchDegrees`: direction of the 22-yard strip.
- `startDepth`: metres from the boundary to the first row (at least 3). `startHeight`: height of the first row.
- `blocks`: how many blocks to split the stand into, with stairs between; 0 chooses. They are named "Pavilion Block 1 · Lower" and so on.

Map data has no stand names, rows or prices for most grounds, so the importer names stands by direction and estimates the rest. Correct them from the official seating plan **before** selling tickets: changing a stand's `id`, `rows` or `blocks` changes its seat IDs.

### Checking venue files

```bash
./scripts/check-venues.sh            # every venue
./scripts/check-venues.sh wembley    # one venue
```

Run it after importing or editing a venue. It explains every mistake (`Stand "East Stand": rows is missing`), changes nothing, and exits with 1 if there are any. The server applies the same rules when it starts: a venue with mistakes is left out and logged, and all the others keep working. Restart the server to load changes.

---

## How it works

### Modules

```
┌─────────── :app (Android) ───────────┐        ┌──────── :server (Ktor, JVM) ────────┐
│ Compose screens + ViewModels         │  HTTP  │ BookingRoutes (REST + WebSocket)    │
│ SceneView 3D rendering               │◄──────►│ FakeBookingApi (booking engine)     │
│ RemoteBookingApi / EventRepository   │   WS   │ SqliteBookingStore (database)       │
└────────────────┬─────────────────────┘        │ OSM importer (command-line tool)    │
                 │                              └───────────────┬─────────────────────┘
                 └────────────── both use ──────────────────────┘
                     :shared (plain Kotlin): models, wire format, booking engine,
                     payments sandbox, venue data, 3D model (.glb) generation
```

- **`:shared`** is plain Kotlin, so the same code runs on the phone and the server: data models, the JSON wire format, the booking engine, the payment sandbox, venue layouts and the generator that turns a venue layout into a 3D model.
- **`:server`** is a Ktor (Netty) server. It wraps the shared booking engine with HTTP routes, a WebSocket for live seat changes, and SQLite storage.
- **`:app`** is the Android app: Jetpack Compose, MVVM with `StateFlow`, SceneView (Filament) for 3D, Ktor client with OkHttp.

Versions: Kotlin 2.2.10, AGP 9.5.3, compileSdk 37, minSdk 24, Ktor 3.3.3, SceneView 3.6.0, kotlinx-serialization 1.9.0, coroutines 1.10.2, ZXing 3.5.3, sqlite-jdbc 3.49.1.0.

### The booking flow, end to end

1. **Event list.** `EventListScreen` loads `GET /events`.
2. **Loading an event.** `EventLoaderViewModel` fetches the event with its venue layout (`GET /events/{id}`) and the venue's 3D model (`GET /venues/{id}/model.glb`). The server generates the model from the layout with `StadiumModelBuilder`, so 3D stands always line up with the seat IDs used for booking.
3. **Overview.** `VenueScreen` shows the stadium from above in SceneView. A 2D overlay (`StadiumOverlay`) draws stand outlines and prices (where two labels with the same price would overlap, only one is drawn). Tapping a stand shows free seats and price. Taps are matched to stands with the app's own camera math (`Camera.kt`), not Filament picking.
4. **Live seats.** `VenueViewModel` subscribes to `WS /events/{id}/seats/live`. The server pushes a map of seat → claim (HELD or BOOKED, and whether it's yours). Seats with no claim are free.
5. **Stand view.** Tapping again zooms into the stand. `SeatModels` builds the seats with `SeatModelBuilder`, coloured by state (free, held, booked, yours, in your basket), in small blocks so a seat change rebuilds only its block (see *Seats and crowd* below).
   - **Sliding along the stand.** Long stands (Wembley's sides are about 100 m) don't fit on screen, so dragging sideways slides the camera along the stand, up to both ends; the seats follow the finger. Pinch zooms. Opening another stand starts from its middle.
   - **Mini map** (`StandMiniMap`). A small "YOU ARE HERE" map above the bottom panel shows every seat of the stand as a dot in its booking colour (booked and held dimmed), the pitch edge at the bottom, and a white frame around the part on screen. Tap or drag on it to jump there. Its left and right always match the screen's, for any stand. It hides while the basket or a booking confirmation is open.
   - **Bottom panel.** The ⌄ handle folds the panel to one line; tapping the line opens it again. Picking another stand or seat opens it automatically.
6. **Seat view.** Tapping a seat moves the camera to that seat's eye position so you see the pitch from there.
7. **Basket.** "Hold" or "Add seat" calls `POST /events/{id}/holds`. The server keeps one basket per user per event, with one shared deadline (default 120 s). The app counts down; when the server's feed shows your hold vanished, the app knows it expired.
8. **Checkout** (see below). A successful payment turns the hold into a booking and returns a `Ticket`.
9. **My tickets.** `GET /me/tickets`. The app keeps a JSON copy (`TicketStore`) so tickets show offline; when the server answers, its list replaces the copy. Each ticket's QR code (drawn with ZXing) is the signed code described below.
10. **Cancel, transfer, gate.** See *Tickets after purchase* below.

### Tickets after purchase

- **Signed codes.** The server signs every ticket code with HMAC-SHA256 (`TicketSigner`): `TB1|<ref>|<event>|<issue>|<signature>`. Editing any character or making one up breaks the signature. The key is created once at `server/data/ticket-signing.key` (or set `TICKET_SIGNING_KEY` as hex); never commit or share it: whoever has it can make valid tickets.
- **Gate** (`POST /gate/scan`, the *Gate* button in My tickets). Answers ADMIT (and marks the ticket used), ALREADY USED, CANCELLED, OLD COPY, EVENT ENDED or NOT VALID. The scanner screen uses the camera (ZXing Android Embedded) or a typed code.
- **Cancel** (`POST /me/tickets/{ref}/cancel`). Before kick-off and before the gate scans it: the seats go back on sale, the payment becomes REFUNDED (in full, at once, in the sandbox) and the ticket is kept as CANCELLED.
- **Transfer** (`POST /me/tickets/{ref}/transfer`). Same rules. The ticket moves to the account with that email (they must have signed in once, with a confirmed email), its *issue* number goes up, so the sender's old code is recognised as an OLD COPY.
- **Saved stadium models.** The server sends each model with an ETag (a hash of its bytes). The phone keeps the model in its cache folder and next time sends `If-None-Match`; an unchanged model costs a 304 answer with no download. With no connection the saved copy is used.

### Checkout and payments

Modelled on how real processors such as Stripe work, so a real provider can replace the fake one without changing the screens much:

```
App                                     Server
 │ POST /holds/{id}/payments  ───────►  startPayment: prices the basket itself, creates PaymentIntent
 │ ◄─────── PaymentIntent(amount)        (status REQUIRES_PAYMENT)
 │ TestCards.tokenize(number, exp, cvc)   ← card checked on the phone, only a token leaves it
 │ POST /payments/{id}/confirm {token} ►  checks hold still exists, unexpired, same seats
 │                                        FakePaymentGateway.charge(token):
 │ ◄── SUCCEEDED + Ticket                   approve       → book seats (one DB transaction)
 │ ◄── REQUIRES_ACTION                      authenticate  → wait for verify step
 │ ◄── FAILED + reason                      decline / insufficient funds → hold kept, retry allowed
 │ POST /payments/{id}/authenticate ──►  approve → book; refuse → FAILED
```

Safety rules in the engine:
- The amount always comes from the server.
- The hold is checked before every charge, so an expired or changed basket is never charged.
- A payment that already succeeded returns the same result when repeated (safe retries).
- The booking, its payment record and the hold's removal are written in one database transaction.

### The booking engine (`FakeBookingApi`)

The same class runs inside the server (with `SqliteBookingStore`) and inside the app in `fake` mode (with `NoBookingStore`). It:
- keeps holds, bookings, payments and one live `StateFlow` of seat claims per event, all guarded by one `Mutex`;
- schedules an expiry job per hold;
- writes to the store **before** changing memory, so a failed write leaves state unchanged;
- on start, reloads bookings, payments and still-valid holds, and drops holds that expired while the server was down;
- optionally runs a "crowd" that holds and buys random seats, so the map looks alive.

### 3D rendering

- **Models** are generated, not downloaded: `GlbWriter` writes glTF binary files. `StadiumModelBuilder` makes the stadium (stands, corners, roofs, pitch, masts, dugouts; `CricketField` draws the field of a cricket ground) and `SeatModelBuilder` makes the seats.
- **Seats and crowd.**
  - *Two levels of detail.* The stand you're browsing or sitting in (and the other tier of that side) gets detailed seats and people: bucket seats with armrests, and spectators with legs, arms, head and hair, some with a team scarf, leaning in or cheering (~150 triangles each, the same person per seat every time). Everything else, including the whole overview, stays simple boxes (~20 triangles), so the overview costs no more. Still stylised; photo-real people would need artist-made models.
  - *Blocks.* Each stand is split into blocks of up to 6 rows × 32 seats (about 190 seats), each its own small model (Wembley: 170 blocks). When a seat is held or booked only its block is rebuilt and reloaded, not the whole stand. Changes are checked every 0.3 s. One object per seat (20,000+) would cost more to draw than it saves.
  - *One draw call per block.* Colours are stored per vertex (`COLOR_0`) with one shared material, so a block draws in one go whatever its mix of shirts, skin and status colours.
- **Corner stands** (`CornerStands`) fill each corner with a bookable stand per tier. Their rows get longer as they rise, following the neighbouring stands' ends, and a stair aisle with a handrail runs up each side to separate them from the side stands.
- **Cricket grounds** have no corners or dugouts. `RingStands` splits their curved stands into straight blocks of up to 26 m or 25°, each turned to face the middle, with a stair aisle between neighbours. The curve is therefore made of short straight pieces.
- **Dugouts** (football only) sit on the main side (the long side whose lower tier costs most), between the touchline and the advertising boards, either side of halfway. Each has a tinted roof, glass ends, bench seats with substitutes (generic red and white kits, the same for every event) and staff, and a dashed technical area on the grass. The fourth official's desk is at halfway.
- **Raised main stand.** So the dugouts don't block the front rows, every tier on the main side is lifted until a front-row spectator's eyes are 2.3 m above the dugout roofs (2.5 m higher at Wembley and the demo stadium). Other sides keep their height; corner stands next to the main side sit halfway between. Sizes and the clearance are in `Dugouts.kt`; raise `CLEARANCE` there to lift the stand further. This applies to imported football stadiums too.
- **SceneView** renders them on a `TextureSurface` with night lighting. Note: SceneView's `Scale(x = 1f)` means (1, 0, 0) and flattens a model; always pass `Scale(1f, 1f, 1f)`.
- **Camera** (`Camera.kt`) holds orbit, stand and seat camera positions (the stand pose takes a `slide` offset along the stand, limited by `standSlideLimit`), moves between them smoothly (`CameraPose.blend` orbits around a gliding target, with no hop), fits the overview to each venue's size (`BowlGeometry.extent`; cricket ovals start north-up), and projects screen taps into the world (vertical FOV 55°, near plane 0.3).

### Networking

- **Finding the server.** The phone broadcasts a question on UDP port 8080 (`Discovery`), every running server answers with its ID, name and port (`DiscoveryResponder`), and `ServerFinder` picks one. If nobody answers it tries `127.0.0.1:8080` (USB with `adb reverse tcp:8080 tcp:8080`) and, on an emulator, `10.0.2.2:8080`.
- **Plain HTTP** is allowed to any address in all builds, because the server's address isn't known in advance.
- **`targetSdk` is 36 on purpose.** Android 17 blocks apps targeting 37 from the local network unless the user grants a permission; apps targeting 36 need none.

---

## REST and WebSocket API

Every request carries a Firebase ID token (or `X-User-Id` in development mode). JSON everywhere.

| Method and path | Body | Responses |
|---|---|---|
| `GET /health` | | 200 |
| `GET /server-info` | | `{id, name, port, firebaseProject}`: which computer this is, and whose sign-ins it accepts (null without sign-in) |
| `GET /events` | | 200 list of events |
| `GET /events/{eventId}` | | 200 event with its venue layout (with OSM attribution if imported), 404 |
| `GET /venues/{venueId}` | | 200 venue layout |
| `GET /venues/{venueId}/model.glb` | `If-None-Match` header (optional) | 200 binary 3D model with ETag · 304 unchanged |
| `GET /events/{eventId}/seats` | | 200 snapshot of seat claims |
| `WS /events/{eventId}/seats/live` | | stream of seat-claim updates |
| `GET /events/{eventId}/holds/active` | | 200 your active basket, 204 none |
| `POST /events/{eventId}/holds` | `{"seatIds":[…]}` | 201 hold · 409 SEAT_UNAVAILABLE (+seatIds) · 422 TOO_MANY_SEATS (+max) |
| `DELETE /holds/{holdId}` | | 204 |
| `DELETE /holds/{holdId}/seats/{seatId}` | | 200 remaining hold · 204 basket now empty |
| `POST /holds/{holdId}/payments` | | 201 PaymentIntent · 410 HOLD_EXPIRED |
| `POST /payments/{paymentId}/confirm` | `{"cardToken":"…"}` | 200 PaymentResponse (SUCCEEDED / REQUIRES_ACTION / FAILED) · 410 HOLD_EXPIRED · 409 BASKET_CHANGED · 403 · 404 |
| `POST /payments/{paymentId}/authenticate` | `{"approve":true}` | same as confirm |
| `GET /me/tickets` | | 200 your tickets, newest first, each with its signed `qr` |
| `POST /me/tickets/{ref}/cancel` | | 200 cancelled ticket · 409 CANCELLED / USED / EVENT_STARTED · 403 NOT_YOURS · 404 |
| `POST /me/tickets/{ref}/transfer` | `{"toUserId":"…"}` | 200 ticket as the new owner has it, without its `qr`. `toUserId` is an email address (a user ID only without sign-in) · 422 BAD_RECIPIENT · 409 · 403 · 404 |
| `POST /gate/scan` | `{"code":"TB1|…"}` | 200 `ScanResult` (verdict, message, ticket) |

The full contract is documented in `shared/.../api/WireFormat.kt`.

---

## Database

SQLite at `server/data/bookings.db`, in WAL mode with foreign keys on. The schema is upgraded automatically on start using `PRAGMA user_version` (current version 2).

| Table | Holds |
|---|---|
| `counters` | Next ID for holds, payments and booking refs (never repeat, even after restart) |
| `bookings` | One row per booking: ref, current owner, event, total, time, full ticket JSON (status, issue, scanned-in time, refund). Cancelled bookings stay as a record |
| `booked_seats` | Seat ownership; primary key (event, seat) so the database itself refuses a double sale. Deleted with its booking |
| `holds`, `held_seats` | Open baskets with deadline and seat order |
| `payments` | Every checkout and its latest status (including declines and refunds), with the PaymentIntent JSON |

Look inside with `sqlite3 server/data/bookings.db` (stop the server before editing by hand; it keeps state in memory).

---

## Not production-ready yet

| Area | Now | Needed |
|---|---|---|
| Login | Done: Google and email/password sign-in via Firebase, tokens checked on the server | Phone sign-in; roles in a database instead of `STAFF_EMAILS` |
| Payments | Sandbox | A real provider (Stripe, Adyen…) via its app library and server confirmation |
| Gate | Done: signed codes, and only accounts in `STAFF_EMAILS` can scan | Staff roles in a database |
| Names and data | Real stadium and club names as placeholders | Licensing; keep OSM attribution (ODbL) |
| Transport | Plain HTTP on the local Wi-Fi | HTTPS |
