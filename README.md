<p align="center"><img src="docs/media/icon.png" alt="TicketBooker icon: a gold ticket with a football pitch inside" width="96"></p>

# TicketBooker

**Book stadium seats in 3D.** Pick an event, see the stadium from above, tap a stand for its prices and free seats, zoom in, check the view from any seat, hold seats in a basket, pay (test mode) and get a ticket with a QR code. Android app (Jetpack Compose + SceneView) with a Kotlin/Ktor backend.

<p align="center">
  <img src="docs/media/demo.gif" alt="Opening an event, choosing a stand, sliding along it and checking the view from a seat" width="270">
</p>

<p align="center"><sub>Higher-quality clip: <a href="docs/media/demo.mp4">demo.mp4</a></sub></p>

| Events | Stadium overview | Stand info | Stand view |
|:---:|:---:|:---:|:---:|
| <img src="docs/media/01-events.png" width="200"> | <img src="docs/media/02-overview.png" width="200"> | <img src="docs/media/03-stand-info.png" width="200"> | <img src="docs/media/04-stand-view.png" width="200"> |
| **View from a seat** | **Basket and hold timer** | **Checkout (test mode)** | **Booked** |
| <img src="docs/media/05-seat-view.png" width="200"> | <img src="docs/media/06-basket.png" width="200"> | <img src="docs/media/07-checkout.png" width="200"> | <img src="docs/media/08-booked.png" width="200"> |
| **My tickets** | **Sign in** | **Sign up** | |
| <img src="docs/media/09-my-tickets.png" width="200"> | <img src="docs/media/00-sign-in.png" width="200"> | <img src="docs/media/00-sign-up.png" width="200"> | |

### Features

- **3D stadium** built in code from a venue layout: stands in two tiers, corner stands with stairs and railings, roofs, floodlights, dugouts, a raised main stand. One stadium is imported from OpenStreetMap.
- **Live seat map** over a WebSocket: free, held, booked, your hold and yours, updated as other people book.
- **Stand view** with sliding along long stands and a "you are here" mini map; **seat view** to look around from any seat.
- **Basket** of up to 6 seats with one shared hold timer, plus "find N seats together".
- **Sandbox payments** modelled on real card processors: server-side pricing, declines, card verification, safe retries. Nothing is ever charged.
- **Sign-in** with Google or email and password (sign-up page, password reset; email accounts must be confirmed before first sign-in), checked by the server on every request.
- **My tickets** with **signed QR codes**, saved for offline use, expiring after the event.
- **Cancel and refund** before kick-off, and **transfer** a ticket to someone by their email address (the old copy stops working).
- **Gate scanner** for staff only (`STAFF_EMAILS`): camera or typed code; admits each ticket once and spots forged, cancelled and transferred-away codes.
- **Stadium models saved on the phone**, downloaded again only when they change.
- **Rolling event dates** with countdowns, in the phone's time zone; event search.
- **Ktor server** with SQLite, so bookings survive restarts; simulated crowd of other buyers.

**Stack:** Kotlin · Jetpack Compose · Material 3 · SceneView/Filament · Ktor (server and client) · kotlinx.serialization · SQLite · ZXing.

📖 **New to the project?** Read the [Project Guide](docs/PROJECT_GUIDE.md): how everything works, every file explained, problems we solved, scaling, and Q&A.

> **Development project only.** Payments are a sandbox, and real stadium and team names (Wembley, Eden Gardens, Wankhede, FC Barcelona) are placeholders: their seats, rows and prices are estimates. See [Not production-ready yet](#not-production-ready-yet).

---

## Contents
1. [Download and use the app](#download-and-use-the-app)
2. [Quick start for developers](#quick-start-for-developers)
3. [Test data cheat sheet](#test-data-cheat-sheet): test cards, users, settings, error cases
4. [How it works](#how-it-works)
5. [REST and WebSocket API](#rest-and-websocket-api)
6. [Database](#database)
7. [What each file does](#what-each-file-does)
8. [Tests](#tests)
9. [Not production-ready yet](#not-production-ready-yet)
10. [License](#license)

---

## Download and use the app

You need an Android phone (Android 7 or later) and a computer on the **same Wi-Fi**. The computer runs the booking server; the app doesn't work without one.

### 1. Install the app on your phone

**[⬇ Download TicketBooker 1.0 (APK, 30 MB)](https://github.com/Raldhu/TicketBooker/releases/download/v1.0/TicketBooker-v1.0.apk)**

1. Open this page on your phone and tap the link above. Other versions are on the [releases page](https://github.com/Raldhu/TicketBooker/releases), under **Assets**.
2. Open the downloaded file. If Android asks, allow your browser to install unknown apps, then go back and tap **Install**.
3. If Play Protect warns about an unknown developer, that's because the app isn't on Google Play. Continue only if you downloaded it from this page.

If it says "App not installed", uninstall any older copy of TicketBooker and try again.

### 2. Start the server on your computer

You need [Git](https://git-scm.com/downloads) and a [JDK](https://adoptium.net), version 17 or later. In a terminal (on Windows, use Git Bash):

```bash
git clone https://github.com/Raldhu/TicketBooker.git
cd TicketBooker
./scripts/start-server.sh
```

The first start downloads what it needs and can take a few minutes. It's ready when it prints `Server is up.` If the computer's firewall asks, allow access. To stop it later, run `./scripts/stop-server.sh`.

### 3. Book a seat

1. Open TicketBooker. It finds your computer by itself. If it can't, type the address the computer printed, or see [Connecting phones](#connecting-phones).
2. Create an account with your email and tap the link sent to you, or continue with Google.
3. Pick an event, tap a stand, then tap **View seats**.
4. Tap a seat to see the view from it, then **Hold this seat**. You can hold up to 6 seats; a timer shows how long they're yours.
5. Open your basket and pay with a test card: `4242 4242 4242 4242`, any future expiry date and any 3-digit CVC. **Nothing is ever charged**, and real cards are refused.
6. Your ticket and its QR code are under **My tickets**, even when you're offline.

Friends on the same Wi-Fi can install the app too and book from the same seats. These are demo tickets: they don't admit you to a real event.

---

## Quick start for developers

Start the server on any computer, and open the app on any phone on the same Wi-Fi. The app finds the server by itself; no address to set, in debug or release builds.

```bash
./scripts/start-server.sh             # build and start the server in the background
./scripts/start-server.sh --install   # also build the app and install it on a USB-connected phone
./scripts/stop-server.sh              # stop it
./scripts/start-server.sh --reset-db  # delete all bookings (asks first; server must be stopped)
```

Run scripts with `./` (from the project root) or `./scripts/...`. Typing only `stop-server.sh` gives "command not found".

- Server log: `server/run/server.log`
- Database: `server/data/bookings.db`
- Run every test: `./gradlew test`

**App build options** (pass with `-P` to Gradle):

| Option | Default | Meaning |
|---|---|---|
| `bookingBackend` | `remote` | `fake` runs the whole booking engine inside the app, no server needed |

Example: `./gradlew :app:installDebug -PbookingBackend=fake`

### Connecting phones

- The event list shows which computer the app is connected to. Tap **Change** to pick another one or type an address.
- The app remembers its server and finds it again when the computer's address changes. If that server is gone and exactly one other is running, it uses that one; with several, it asks.
- **To share seats and tickets, all phones must use the same server.** Each computer has its own bookings database.
- **On another computer:** copy the project there, plus `app/google-services.json` (it isn't in git), and run `./scripts/start-server.sh`. It needs a JDK; the Android SDK is only needed to build the app. Without `google-services.json` the server runs in development mode, which doesn't check who users are. On Windows, run the script in Git Bash.
- **Phone doesn't find the server?** Allow port 8080, both TCP and UDP, in the computer's firewall (Linux: `sudo ufw allow 8080`; Windows and macOS: click Allow when asked). Turn off any VPN on the phone. Guest and office Wi-Fi often stops devices from talking to each other: use a home network or a phone hotspot.
- **Use networks you trust.** Traffic is plain HTTP, and the app connects to any TicketBooker server that answers.

### Release build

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
5. To publish it, create a [new GitHub release](https://github.com/Raldhu/TicketBooker/releases/new) with a tag such as `v1.0` and attach the APK. Raise `versionCode` and `versionName` in `app/build.gradle.kts` before each later release, and update the download link in [Install the app](#1-install-the-app-on-your-phone).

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
| `GET /server-info` | | `{id, name, port}`: which computer this is |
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
| `POST /me/tickets/{ref}/transfer` | `{"toUserId":"…"}` | 200 ticket as the new owner has it · 422 BAD_RECIPIENT · 409 · 403 · 404 |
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

## What each file does

### Project root and scripts

| File | Purpose |
|---|---|
| `settings.gradle.kts` | Declares the modules `:app`, `:shared`, `:server` |
| `gradle/libs.versions.toml` | All library versions in one place |
| `app/build.gradle.kts` | Android build; release signing; `bookingBackend` switch |
| `server/build.gradle.kts` | Server build; `installDist`; `importOsmStadium` and `checkVenues` tasks |
| `shared/build.gradle.kts` | Plain Kotlin library used by both |
| `scripts/start-server.sh` | Builds and starts the server in the background, waits for `/health`; `--install`, `--reset-db` |
| `scripts/stop-server.sh` | Stops the server by its saved process ID (forces after 10 s) |
| `scripts/import-osm-stadium.sh` | Runs the OpenStreetMap importer |
| `scripts/check-venues.sh` | Checks the venue files and explains any mistakes |

### `:shared`: `shared/src/main/kotlin/com/ticket/booker3d/`

| File | Purpose |
|---|---|
| `model/Models.kt` | Core types: `Event`, `Venue`, `Field` (sport and size), `Stand`, `Seat`, sides and tiers |
| `api/WireFormat.kt` | JSON types sent between app and server (DTOs, requests, responses, errors), the shared `Json` settings, the full endpoint list |
| `data/BookingApi.kt` | The booking contract both sides implement: holds, baskets, payments, tickets. Also `Hold`, `HoldResult`, `Ticket`, `TicketSeat`, `SeatClaim`, and the `payWithTestCard` helper |
| `data/FakeBookingApi.kt` | The booking engine: baskets, expiry timers, payments, bookings, live seat feeds, crowd simulation. `Tickets.describe` builds a ticket from seat IDs |
| `data/BookingStore.kt` | Storage interface the engine writes through (`StoredState`); `NoBookingStore` keeps nothing |
| `data/Dugouts.kt` | Dugout size and position, which side is the main side, and lifting that side's stands so front rows see over the dugouts (applied to every football venue at load) |
| `data/CornerStands.kt` | Generates a bookable corner stand per tier in each of the four corners, between the side and goal-end stands (added to every football venue at load) |
| `data/SeatFinder.kt` | "Find N together": best block of adjacent free seats |
| `data/DemoData.kt` | Built-in demo events and stadium, plus imported venues loaded from resources |
| `data/VenueCheck.kt` | The rules a venue file must follow, with a plain explanation for each mistake |
| `data/VenueCatalogue.kt` | Loads the listed venue files, leaving out any with mistakes or IDs already in use |
| `data/RingStands.kt` | Splits a cricket ground's curved stands into blocks that join up all the way round |
| `data/VenueBuilder.kt` | Turns a compact venue description (stands, rows, seats per row) into full seats with IDs and 3D positions |
| `discovery/Discovery.kt` | How phones and servers find each other: the question, the answer, both sides |
| `tickets/TicketSigner.kt` | Signs and checks ticket codes (HMAC-SHA256, constant-time comparison), key helpers |
| `payments/Payments.kt` | Payment sandbox: `PaymentIntent`, `PaymentStatus`, `PaymentResult`, the test cards and on-phone card checks (`TestCards.tokenize`, Luhn, brand), and `FakePaymentGateway` |
| `geometry/Vec3.kt` | Small 3D vector type (X along a football pitch or east at a cricket ground, Y up, Z across or south, metres) |
| `geometry/StadiumGeometry.kt` | Layout of the generated placeholder stadium |
| `geometry/BowlGeometry.kt` | Derived shapes: corner sections, roofs, terrace steps, how far a venue reaches |
| `model3d/GlbWriter.kt` | Minimal glTF 2.0 binary writer (nodes, meshes, materials, optional per-vertex colours) |
| `model3d/CricketField.kt` | Draws the cricket field: oval, boundary, 30-yard circle, pitch and stumps, sight screens, boards |
| `model3d/StadiumModelBuilder.kt` | Builds the venue's static 3D model from its layout |
| `model3d/SeatModelBuilder.kt` | Builds a block of seats as a model, simple or detailed (bucket seats, seated people), coloured per vertex |
| `resources/venues/index.json` | List of imported venues |
| `resources/venues/wembley.json` | Wembley imported from OpenStreetMap: layout, event, source and licence |
| `resources/venues/eden-gardens.json`, `wankhede.json` | Cricket grounds imported from OpenStreetMap |

### `:server`: `server/src/main/kotlin/com/ticket/booker3d/`

| File | Purpose |
|---|---|
| `server/Application.kt` | Entry point: reads environment variables, opens the database, loads or creates the ticket signing key, creates the engine, starts Ktor, closes the database on shutdown |
| `server/BookingRoutes.kt` | All HTTP routes and the seat WebSocket; checks who owns a hold or payment; ticket cancel, transfer and gate routes; maps results to status codes; caches generated models with ETags |
| `server/db/SqliteBookingStore.kt` | SQLite implementation of `BookingStore`: schema migrations, transactions, loading state at startup |
| `osm/OsmImporter.kt` | Command-line importer: finds a stadium (name, ID or coordinates) via Nominatim, downloads its surroundings via Overpass (falls back to the main OSM API), writes a venue file |
| `venues/CheckVenues.kt` | The venue check command |
| `osm/StadiumAnalysis.kt` | Geometry: picks the stadium's own field (or stops if unsure), fits a rectangle, measures how deep each side's stands are, plans stands, tiers and prices; for cricket, measures all the way round the oval (`planRing`) |
| `resources/logback.xml` | Logging setup |

### `:app`: `app/src/main/java/com/ticket/booker3d/`

| File | Purpose |
|---|---|
| `MainActivity.kt` | Starts the app; simple saved back stack between Events, Event and My tickets screens |
| `AppGraph.kt` | Creates and shares the HTTP client, booking API, repository and ticket cache (manual dependency injection) |
| `data/RemoteBookingApi.kt` | `BookingApi` over HTTP and WebSocket; maps status codes to results; reconnects the seat feed |
| `data/EventRepository.kt` | Loads events, venues and 3D models from the server (`Remote…`) or the built-in demo (`Local…`); saves models on the phone and re-downloads only when the ETag changes |
| `data/ServerFinder.kt` | Finds the server on the Wi-Fi, remembers it, and follows it to a new address |
| `ui/ServerScreen.kt` | Searching, choosing a server, typing an address |
| `data/TicketStore.kt` | Offline copy of tickets in `tickets.json` (atomic writes; replaced by the server's list when online) |
| `ui/EventListScreen.kt` | Event list with a football or cricket drawing on each card, "My tickets" button, server-unreachable hint |
| `ui/EventsViewModels.kt` | Loading states for the event list and for opening one event (event + venue + model) |
| `ui/VenueScreen.kt` | The 3D screen: top bar, hold timer banner, stand, seat, basket and booked cards, opens checkout |
| `ui/VenueViewModel.kt` | All 3D-screen state: camera mode, seat statuses from the live feed, basket and timer, find-together, checkout steps |
| `ui/StandMiniMap.kt` | "You are here" map in the stand view: seat dots by status, the on-screen frame, tap or drag to jump |
| `ui/CheckoutSheet.kt` | Test-mode checkout: order summary, card form with formatting, test card list, processing and verify steps |
| `ui/MyTicketsScreen.kt` | Ticket list with your user ID; tap to show the QR code; Transfer and Cancel & refund with confirmation; cancelled and scanned-in states; offline label |
| `ui/TicketsViewModel.kt` | Shows saved tickets first, then the server's list; cancel and transfer; also `ScannerViewModel` for the gate |
| `ui/ScannerScreen.kt` | Gate scanner: asks for the camera, scans QR codes (or a typed code), shows the verdict in large colours |
| `res/drawable/ic_launcher_*.xml`, `res/mipmap-*/` | App icon: a gold ticket with a pitch inside (adaptive and themed versions; images for Android 7) |
| `ui/theme/Color.kt`, `Theme.kt`, `Type.kt` | Dark night-stadium theme, colours and fonts |
| `render/StadiumScene.kt` | SceneView setup: loads models, lighting, camera, handles taps |
| `render/Camera.kt` | Camera positions (overview, stand with sliding, seat), smooth transitions, fit-to-venue, tap-to-world math |
| `render/SeatModels.kt` | Splits stands into seat blocks, picks each seat's look and detail level, and rebuilds only blocks that changed |
| `render/StadiumOverlay.kt` | 2D layer over the 3D view: sky, stand highlights, price labels; booking colours (`SceneColors`) |
| `AndroidManifest.xml` | Permissions (internet; camera comes with the scanner library and is asked for when used), network security config, scanner screen orientation |
| `res/xml/network_security_config.xml` | Allows plain HTTP, for a server on the same Wi-Fi |

---

## Tests

`./gradlew test` runs 114 tests:

| File | Covers |
|---|---|
| `shared/.../data/FakeBookingApiTest.kt` | Baskets, all-or-nothing holds, 6-seat cap, removing seats, expiry, tickets |
| `shared/.../data/EventScheduleTest.kt` | Rolling dates, occurrence IDs, ticket expiry |
| `app/.../ui/EventTimeTest.kt` | "Today · 21:00 IST" labels and countdowns |
| `shared/.../discovery/DiscoveryTest.kt` | A phone finds a running server; no server; other messages ignored |
| `app/.../data/ServerFinderTest.kt` | One or several servers, remembering, a changed address, another computer, USB, typed addresses |
| `app/.../data/RemoteUrlTest.kt` | Where the live seat connection goes |
| `app/.../ui/EventSearchTest.kt` | Event search ignores case, accents and word order |
| `shared/.../data/CornerStandsTest.kt` | Four corners per tier in football venues, inside the bowl, no seat overlaps |
| `shared/.../data/SeatFinderTest.kt` | Find-together picks |
| `shared/.../model3d/GlbTest.kt` | Generated models are valid; imported venues load; a seat block is one draw call and detail costs more |
| `shared/.../payments/PaymentsTest.kt` | Card checks, every test card's outcome, expired and changed baskets never charged, repeated payments |
| `server/.../BookingRoutesTest.kt` | HTTP routes end to end, including payments, ownership checks, cancel, transfer, gate and model ETags |
| `server/.../db/PersistenceTest.kt` | Bookings, holds, payments, cancellations, transfers and scans survive restarts; the database refuses double sales |
| `shared/.../tickets/TicketLifecycleTest.kt` | Code signing (edits, other keys, old format rejected); admit once; cancel refunds and frees seats; transfer moves ownership and old codes become old copies |
| `server/.../osm/StadiumAnalysisTest.kt` | Stadium analysis on synthetic shapes; choosing the stadium's own field; telling football from cricket; measuring a cricket ground |
| `shared/.../data/RingStandsTest.kt` | Cricket blocks stay in their arc, outside the boundary, and never overlap; mistakes are explained |
| `shared/.../data/VenueCheckTest.kt` | Mistakes in venue files are explained, one bad venue doesn't stop the others, seats without a price can't be bought |
| `app/.../ui/VenueViewModelTest.kt` | Screen logic: basket, find-together, checkout (decline, verify, bad card, expiry), server down |

---

## Not production-ready yet

| Area | Now | Needed |
|---|---|---|
| Login | Done: Google and email/password sign-in via Firebase, tokens checked on the server | Phone sign-in; roles in a database instead of `STAFF_EMAILS` |
| Payments | Sandbox | A real provider (Stripe, Adyen…) via its app library and server confirmation |
| Gate | Done: signed codes, and only accounts in `STAFF_EMAILS` can scan | Staff roles in a database |
| Names and data | Real stadium and club names as placeholders | Licensing; keep OSM attribution (ODbL) |
| Transport | Plain HTTP on the local Wi-Fi | HTTPS |

---

## License

The code is under the [MIT License](LICENSE), © 2026 Raldhu.

Exceptions:
- The venue files in `shared/src/main/resources/venues/` (`wembley.json`, `eden-gardens.json`, `wankhede.json`) are derived from OpenStreetMap, © OpenStreetMap contributors, under the [ODbL](https://opendatacommons.org/licenses/odbl/). Keep the attribution (the app shows it in the 3D view).
- Real club, competition and stadium names are placeholders for demonstration only and belong to their owners. The licence grants no rights to them.
