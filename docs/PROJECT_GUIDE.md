# TicketBooker: Project Guide

This guide explains the whole project in plain language: what the app does, how its parts fit together, how one booking travels through the code, and what every file is for. Read it top to bottom once. After that, use it as a map: when you want to change something, find the feature in Part 4 or the file in Part 6.

The [README](../README.md) covers installing and using the app. The [Reference](REFERENCE.md) has release builds, test cards, settings, the API and the database. This guide is the explanation behind them.

---

## Contents

- [Part 1: What the app does](#part-1-what-the-app-does)
- [Part 2: The big picture](#part-2-the-big-picture)
- [Part 3: Key ideas you need first](#part-3-key-ideas-you-need-first)
- [Part 4: How each feature works](#part-4-how-each-feature-works)
- [Part 5: One booking, start to finish](#part-5-one-booking-start-to-finish)
- [Part 6: Every file explained](#part-6-every-file-explained)
- [Part 7: Tests](#part-7-tests)
- [Part 8: Running, settings and scripts](#part-8-running-settings-and-scripts)
- [Part 9: Common changes, and where to make them](#part-9-common-changes-and-where-to-make-them)
- [Part 10: Major problems we faced, and how we solved them](#part-10-major-problems-we-faced-and-how-we-solved-them)
- [Part 11: Problems we would face at large scale](#part-11-problems-we-would-face-at-large-scale)
- [Part 12: What's left to build for large scale](#part-12-whats-left-to-build-for-large-scale)
- [Part 13: Questions you might be asked, with answers](#part-13-questions-you-might-be-asked-with-answers)
- [Glossary](#glossary)

---

## Part 1: What the app does

TicketBooker is an Android app for booking stadium seats in 3D. Using it looks like this:

1. **Events list.** You see the upcoming events (football and cricket matches and a concert), each with its date, time and a countdown ("Starts in 8h 42m"). A search button filters them by name.
2. **Stadium overview.** You open an event and see the stadium from above, in 3D, with a price label on each stand. Drag to turn it, pinch to zoom.
3. **Stand info.** Tap a stand: a panel shows its price and how many seats are free.
4. **Stand view.** Tap "View seats": the camera flies into the stand. Every seat is coloured: green free, orange held by someone else, red booked, purple your hold, blue yours. Long stands can be slid sideways, and a small "you are here" map shows where you are.
5. **Seat view.** Tap a seat: the camera moves to that seat's position, so you see the pitch as you would from it. Drag to look around.
6. **Hold.** Hold the seat (or "Find 2 together" to grab neighbouring seats). Held seats sit in a basket of up to 6, with a countdown timer. Other people see them as orange.
7. **Pay.** A test-mode checkout takes a test card number. Some test cards succeed, some fail, one asks you to confirm.
8. **Ticket.** After paying you get a ticket with a signed QR code under **My tickets**. It stays readable offline and shows as expired after the event. Before kick-off you can **cancel** it (full refund) or **transfer** it to someone else's user ID.
9. **Gate.** Staff use the **Gate** scanner to check tickets: each one admits once, and made-up, cancelled or transferred-away codes are refused.

Everything updates live. If someone on another phone holds a seat, it turns orange on yours within a moment. A simulated "crowd" also holds and buys random seats, so the map feels alive.

---

## Part 2: The big picture

### Three modules

The code is one Gradle project with three modules:

```
TicketBooker/
├── app/      the Android app (screens, 3D view, talking to the server)
├── server/   the backend: a Ktor web server with a SQLite database
└── shared/   plain Kotlin used by both: data types, booking rules, stadium layouts,
              3D model generation, payment sandbox
```

Beside them, `web/` is the website (React and TypeScript, with its own build) and `e2e/` its browser tests. See [4.17](#417-the-website).

**Why a `shared` module?** The app and server must agree exactly on things like "what does a seat ID look like" and "how is a stadium laid out". Putting that code in one place means it can't drift apart. `shared` contains no Android code and no server code, so both can use it, and it can be tested quickly on the computer.

### How the pieces talk

```
 ┌───────────────── Phone (app) ─────────────────┐        ┌──────── Computer (server) ────────┐
 │                                               │        │                                    │
 │  Screens (Compose)                            │  HTTP  │  BookingRoutes (Ktor)              │
 │     │  show state, send taps                  │ ─────▶ │     │                              │
 │     ▼                                         │        │     ▼                              │
 │  ViewModels (VenueViewModel, ...)             │        │  FakeBookingApi  (booking rules,   │
 │     │  decide what happens                    │  Web-  │     │             holds, payments, │
 │     ▼                                         │ Socket │     │             simulated crowd) │
 │  RemoteBookingApi / RemoteEventRepository ────┼──────▶ │     ▼                              │
 │     (network)                                 │ ◀───── │  SqliteBookingStore (bookings.db)  │
 │                                               │  live  │                                    │
 │  3D: StadiumScene (SceneView) draws .glb      │  seat  │                                    │
 │      models built by shared/model3d           │updates │                                    │
 └───────────────────────────────────────────────┘        └────────────────────────────────────┘
```

- **Plain HTTP calls** (REST) for one-off actions: list events, hold seats, pay, fetch tickets.
- **A WebSocket** for live seat updates. The phone opens one connection per event, and the server pushes "seat X is now held/booked/free" as it happens.
- The **server is the source of truth**. The phone never decides that a seat is free; it asks the server, which checks and either agrees or refuses.

### The layers inside the app (MVVM)

The app follows the standard Android pattern, **MVVM** (Model, View, ViewModel):

| Layer | What it is here | Its job |
|---|---|---|
| **View** | Compose screens: `EventListScreen`, `VenueScreen`, `CheckoutSheet`, `MyTicketsScreen` | Draws the current state. Turns taps into calls on the ViewModel. Holds no booking logic. |
| **ViewModel** | `VenueViewModel`, `EventListViewModel`, `TicketsViewModel` | Holds the screen's state, decides what happens on each action, survives screen rotation. |
| **Model / data** | `BookingApi`, `EventRepository`, `TicketStore` | Fetches and saves data (server, files). |

State flows one way: data → ViewModel → `StateFlow` → screen redraws. Actions flow back: tap → ViewModel function → API call → new state.

### Two backends, one interface

`BookingApi` (in `shared`) is an **interface**: a list of things a booking backend must do (hold seats, pay, list tickets, ...). There are two implementations:

- **`FakeBookingApi`** (shared): does everything in memory. The server uses it as its engine, and the app can use it directly to run with no server at all (`-PbookingBackend=fake`). Tests use it too.
- **`RemoteBookingApi`** (app): sends each call over the network to the server, which passes it to its `FakeBookingApi`.

So the "fake" in `FakeBookingApi` means "not a real ticketing company", not "doesn't work". It's the real rule engine for this project.

---

## Part 3: Key ideas you need first

### Coordinates: where everything is in 3D

The stadium uses metres, with the **centre spot of the pitch at (0, 0, 0)**:

- **x** runs along the pitch's length (goal to goal), **z** across its width, **y** is up.
- The pitch is 105 m × 68 m, so it spans x from −52.5 to 52.5 and z from −34 to 34 (`HALF_LENGTH`, `HALF_WIDTH` in `StadiumGeometry`).
- At a **cricket ground** the middle of the oval is at (0, 0, 0), **x** points east and **z** south. Its size comes from the venue (`Field`: `eastWest` and `northSouth`), and stands are placed by compass direction in degrees: 0 is north, 90 is east.

### Stands, tiers, rows and seats

- A **stand** is one block of seating, for example "Main Stand · Lower". It has a **side** (NORTH, SOUTH, EAST, WEST or CORNER) and a **tier** (0 lower, 1 upper).
- Each stand has **rows** (row 0 is at the front, nearest the pitch) and **seats per row**.
- Each row is 0.85 m deep (`ROW_DEPTH`) and 0.45 m higher than the one in front (`ROW_RISE`). Seats are 0.8 m apart (`SEAT_SPACING`). That's what makes the stand slope upward.
- **Seat IDs** look like `opp-lower-R5-S62`: stand `opp-lower`, row 5, seat 62. They're built the same way everywhere, so the app and server can refer to seats by ID alone.

### Stand frames: one formula for every stand

Placing seats would be messy if every side needed its own maths. Instead every stand has a **frame**: an origin point on the ground plus a direction pointing away from the pitch (`StandFrame(ox, oz, ux, uz)`). Any point in a stand is described by three numbers:

- **along**: sideways along the stand,
- **depth**: how far back from the pitch,
- **height**: how high.

`StadiumGeometry.point(frame, along, depth, height)` turns those into world coordinates. The four side stands get their frame from their side; corner stands and cricket blocks carry their own, angled to face the field. The same formula then places seats, draws stand surfaces, aims the camera and works out which stand you tapped.

**Corner stands get wider towards the back.** A corner is a wedge, so each row is longer than the one in front. `spreadMin` and `spreadMax` say how much each row grows at each end, and `StadiumGeometry.seatsInRow` works out how many seats fit in each row. The blocks around a cricket ground widen the same way, so they use the side CORNER too.

### Seat statuses

The server only stores **claims**: "seat X is HELD by user U (hold H)" or "seat X is BOOKED by user U". The app turns each claim into one of five colours, from the viewer's point of view (`SeatStatus`):

| Status | Meaning | Colour |
|---|---|---|
| AVAILABLE | no claim | green |
| HELD | someone else holds it | orange |
| BOOKED | someone else bought it | red |
| MY_HOLD | you hold it | purple |
| YOURS | you bought it | blue |

"You" is decided by the **user ID**, see below.

### Holds: reserving seats while you pay

A **hold** is a temporary reservation. When you hold seats, the server marks them HELD for you and starts a timer (2 minutes with the scripts; set by `HOLD_TTL_SECONDS`). Holding is **atomic**: you get all the seats you asked for, or none. If the timer runs out before you pay, the server frees the seats, even if your phone is switched off. You can have one hold per event, with up to 6 seats (`MAX_SEATS_PER_HOLD`). Adding a seat joins your existing hold and keeps its deadline.

### Users and sign-in

People sign in with **Firebase Authentication**, either **with Google** or **with an email and password**. Firebase is Google's ready-made login service: it stores the accounts and passwords, sends the "confirm your email" and "reset your password" emails, and gives each person a permanent ID called a **uid**.

How it works, step by step:

1. **The app signs you in with Firebase.** With Google, Android shows its account picker (Credential Manager), and the chosen account's Google token is handed to Firebase. With email, Firebase checks the password itself.
2. **Firebase gives the app an ID token.** It's a short text (a JWT) saying "this is uid X, email Y, verified yes/no, valid for one hour", **signed by Google**. The app gets a fresh one automatically before it expires.
3. **Every request to our server carries it:** `Authorization: Bearer <token>`.
4. **The server checks it** (`FirebaseAuthenticator`): the signature must match Google's public keys, it must be for our project (`ticketbooker-7e64e`), and it must not have expired. Then the uid is the user. Nobody can fake this without Google's private key, so a user can't pretend to be someone else.

Things to know:

- **The server needs no secret for this.** It only uses Google's *public* keys (downloaded from Google and cached). There is no service-account file.
- **Email accounts must be confirmed before first use.** Sign-up creates the account, sends a confirmation link and signs straight out ("Confirm your email" page). Signing in is refused until the link is clicked (a new link is sent each time someone tries). The server refuses such accounts too, and ignores any email Google/Firebase hasn't verified, so nobody can sign up with someone else's address to receive their tickets or get staff rights. (Firebase can't confirm an address before the account exists: the link belongs to an account.)
- **Old tickets come along.** Before login existed, each install had a random ID such as `device-1571211a` (saved in `files/user-id`). On first sign-in the app asks the server to move that ID's tickets into the account (`POST /me/claim-device`), once per phone.
- **Development mode.** Without `app/google-services.json` the app builds without sign-in, and a server without `FIREBASE_PROJECT_ID` trusts an `X-User-Id` header instead. The tests run this way. Never put a development-mode server on the internet.
- **Staff** (who may use the gate scanner) are listed in the server setting `STAFF_EMAILS`.

### 3D models are generated, not drawn by an artist

There are no 3D model files in the project. Code builds them:

- `StadiumModelBuilder` builds the stadium (pitch, stands, roofs, floodlights, dugouts) from the venue layout. The server builds it once per venue and sends it to the phone.
- `SeatModelBuilder` builds the seats and the people in them on the phone, because their colours change as people book.

Both write the standard **.glb** format (binary glTF, the "JPEG of 3D") through `GlbWriter`. **SceneView**, a 3D library built on Google's **Filament** engine, draws them.

### Event dates roll forward

The events have no fixed dates. Each event is a **series** that repeats, for example "El Clásico every 2 days at 21:00". `EventSchedule` always shows the next date that hasn't finished. Each date is its own event, with an ID like `ev-clasico-20261217`, so bookings for one date never mix with another. A ticket counts as **expired** 3 hours after kick-off, and then the next date appears.

---

## Part 4: How each feature works

### 4.1 Events list and search

- `EventListViewModel` asks the `EventRepository` for events. The server builds them from `DemoData.events(now)`: the next date of every series, soonest first.
- `EventListScreen` shows a card per event, with a gradient picked by its position in the list so neighbouring cards differ.
- **Time label** (`EventTime.label`): "Today · 21:00 IST", "Tomorrow · ...", or a weekday and date further out. Android writes India's time zone as "GMT+05:30", so the code replaces it with "IST" by hand (and with GMT/BST for London).
- **Countdown** (`EventTime.countdown`): "Starts in 8h 42m", "Live now" during the event. `rememberNow()` refreshes it every 30 seconds.
- **Search** (`matches()`): every word you type must appear somewhere in the title, teams, subtitle, venue or category. Case and accents are ignored, so "atletico" finds "Atlético".

### 4.2 Opening an event: loading the stadium

`EventLoaderViewModel` loads two things:

1. **The event and its venue layout** (`GET /events/{id}` and `GET /venues/{id}`). The layout is small JSON: per stand only its size, position and price, with no seats. The phone generates the seats itself with `VenueBuilder.build`, which is much smaller to download than 20,000 seats.
2. **The stadium model** (`GET /venues/{id}/model.glb`), built once by the server and cached.

Both are cached in memory in `RemoteEventRepository`, so opening the same stadium again is instant.

### 4.3 The 3D view and camera

`VenueScreen` is the main screen. It stacks two layers:

- **`StadiumScene`** (bottom): the SceneView 3D view, which draws the stadium model and the seat models.
- **A Compose `Canvas`** (top): draws flat things over the 3D picture: price labels, the highlighted stand's outline, the selected seat ring. `StadiumOverlay.kt` holds this drawing.

Both layers must agree exactly on where things are, so they share one camera: `Camera` in `render/Camera.kt`. It turns a 3D point into a screen position (`project`), which is also how taps are matched to stands and seats.

**The view mode** (`ViewMode`) decides where the camera goes:

| Mode | Camera | Made by |
|---|---|---|
| `Overview` | high above the stadium, orbiting the centre | `CameraRig.overview` |
| `StandFocus(standId)` | in front of the stand, looking at it, slidable sideways | `CameraRig.stand` |
| `SeatView(standId, seatId)` | at the seat's eye height, looking at the pitch | `CameraRig.seat` |

**Smooth flights:** when the mode changes, the screen animates from the old camera position to the new one with `CameraPose.blend`. It moves around the centre in an arc and changes distance evenly (on a log scale), so the camera doesn't bob up and down or jump.

**Gestures** (`onTransform` in `VenueScreen`): in the overview, drag turns the stadium and pinch zooms. In the stand view, a sideways drag slides along the stand (up to `CameraRig.standSlideLimit`). In the seat view, drag looks around.

**Tapping** (`onTap`): in the overview, `pickStand` checks which stand's outline (projected onto the screen) contains your finger. In the stand view, `pickSeat` finds the nearest seat within 24 dp of your finger.

**Roofs out of the way:** when you're inside a stand, its roof (and the roof of the other tier on that side) is hidden, or it would block the camera (`hiddenRoofs`, using `BowlGeometry.sameSection`).

### 4.4 Seat colours and people, updated piece by piece

`render/SeatModels.kt` keeps the seat models in step with the live seat states.

- **Two looks** (`SeatStyle`):
  - **STATUS:** each seat is coloured by booking state. Used for the stand you're browsing.
  - **REALISTIC:** taken seats show a person in a random shirt, and free seats show an empty plastic seat. Used for the other stands and in the seat view, so the stadium looks like a crowd.
- **Two levels of detail:**
  - **Simple boxes** (about 20 triangles per seat) everywhere far away, including the whole overview.
  - **Detailed** (about 150 triangles) only for the stand you're in and its other tier: bucket seats with armrests, and people with legs, arms, hair, sometimes a scarf, leaning in or cheering.
  - Each seat always gets the same person, because its look comes from a hash of the seat ID.
- **Blocks:** each stand is split into blocks of up to 6 rows × 32 seats (`seatChunks`). Each block is its own small model.
  - Every 0.3 s the code computes a cheap fingerprint of each block (its seats' states, style, detail, selection).
  - Only blocks whose fingerprint changed are rebuilt, on a background thread, so when one seat is held only its ~190-seat block is rebuilt, not the whole stand.
  - `StadiumScene` keys each 3D node by block ID, so only that node is reloaded.
- **One draw call per block:** colours are stored per vertex (`COLOR_0` in the .glb) with one shared white material. A block with 30 different shirt colours is still drawn in one go.

### 4.5 Stand sliding and the mini map

Long stands (up to 100 m) don't fit on screen. In the stand view:

- A sideways drag changes `standSlide`, which moves the camera along the stand, limited to its ends.
- `alongRunsRight()` works out whether "along" points right or left on screen for this stand, so the drag always moves the way your finger goes.
- **`StandMiniMap`** shows every seat as a tiny dot in its colour, with a white frame for the part on screen. Tap or drag on it to jump there.

### 4.6 Holding seats and the basket

In `VenueViewModel`:

- **`holdSeat(seatId)`** or **`holdBestTogether(standId)`** → `addSeats`, which calls `api.holdSeats`. `SeatFinder.bestTogether` picks the best free run of N neighbouring seats, preferring the middle of the stand and rows nearer the front.
- On success `applyHold` fills the **basket** (`BasketUi`: the seats, total price and seconds left). A ticker counts down every second.
- `removeSeat` takes one seat out. `releaseHold` lets them all go.
- If the hold expires, or the server frees it, `endHold` clears the basket and shows a message.
- **Reopening the screen** calls `api.activeHold`, so a basket survives leaving and coming back.
- **Seats taken by someone else** while you watch: the server refuses the hold (`SeatUnavailable`) and the app explains why.

### 4.7 Payments (test mode)

This copies how real card processors (such as Stripe) work, without real money. It lives in `shared/payments/Payments.kt` plus the payment parts of `FakeBookingApi`.

1. **Start checkout:** `startPayment(holdId)` creates a **PaymentIntent** on the server. The **server** sets the amount from its own prices; the phone never says how much to charge.
2. **Card entry:** the user types a card in `CheckoutSheet`. On the phone, `TestCards.tokenize` checks it (Luhn checksum, expiry in the future, 3–4 digit CVC) and turns it into a **token** such as `tok_test_approve_visa_4242`. Only the token goes to the server, never the card number, as with real processors. Real card numbers are refused.
3. **Charge:** `pay(paymentId, token)`. `FakePaymentGateway.charge` reads the outcome from the token:
   - `4242 4242 4242 4242` and `5555 5555 5555 4444`: approved.
   - `4000 0000 0000 3220`: **needs confirming** (like the bank's "is this you?" screen). The app shows a confirm step, then calls `authenticate`.
   - `4000 0000 0000 0002`: declined.
   - `4000 0000 0000 9995`: insufficient funds.
4. **Safety checks** before charging (`problemWithHoldLocked`): if the hold has expired → `HoldExpired`; if the basket changed since checkout started → `BasketChanged`. Either way, **no charge**.
5. **Success** (`settleLocked`): the seats switch from HELD to BOOKED, a ticket is created, and the payment, booking and seats are saved in one database transaction.
6. **Safe retries:** if the phone sends "pay" twice (for example after a network glitch), the second call returns the same result instead of charging again.

`CheckoutUi.Step` tracks the screen: STARTING → ENTER_CARD → PROCESSING → (VERIFY) → done. While PROCESSING, the hold timer can't wipe the checkout.

### 4.8 Tickets and QR codes

- A **ticket** (`Ticket`) is self-contained: booking reference (like `TB-1217-18`), event, seats, price, card used and start time. It doesn't need the server to be displayed.
- `MyTicketsScreen` splits tickets into upcoming, cancelled and expired (the last two greyed out). At the top it shows **your user ID** with a Copy button: that's what a friend types to send you a ticket.
- **Offline:** `TicketsViewModel` shows the copy saved in `files/tickets.json` (`TicketStore`) at once, then asks the server. When the server answers, **its list replaces the saved copy**, so a ticket you transferred or cancelled doesn't linger. With no connection it keeps the saved copy and says it's offline.

### 4.9 Signed QR codes and the gate scanner

**The problem:** a QR code is just text. If the text were simply "booking TB-1217-18", anyone could make a QR code for any booking.

**The fix: a signature** (`shared/.../tickets/TicketSigner.kt`). The code looks like:

```
TB1|TB-1217-18|ev-clasico-20261217|1|9f1c2e...
 │      │              │            │     └─ signature
 │      │              │            └─ issue number (goes up on every transfer)
 │      │              └─ event (that date)
 │      └─ booking reference
 └─ format version
```

- The signature is an **HMAC-SHA256** of everything before it, made with a **secret key only the server has**. Change one character and the signature no longer matches; without the key nobody can make a new one. (Only the first 16 of HMAC's 32 bytes are used, to keep the QR code small; that's still far beyond guessing.) Signatures are compared in constant time, so response timing reveals nothing.
- **The key** is created once at `server/data/ticket-signing.key` (readable only by your user, ignored by git), or given as `TICKET_SIGNING_KEY`. It survives restarts, so codes keep working. **Anyone with this file can make valid tickets**; keep it secret.
- The server adds the signed code (`Ticket.qr`) to every ticket it returns. It isn't stored: it's recomputed, so it always reflects the current issue number.

**The gate** (`POST /gate/scan`, the **Gate** button on My tickets, `ScannerScreen`):

1. Staff tap **Scan with camera**. The app asks for camera permission itself (if refused, it says so and offers the type-in field), then opens the scanner from the *ZXing Android Embedded* library. A code can also be typed or pasted, which is handy for testing.
2. The code goes to the server, which checks, in order:

| Check | Verdict | Colour |
|---|---|---|
| Signature wrong, or no such booking | **NOT VALID** (FORGED) | red |
| Booking cancelled | **CANCELLED** | red |
| Issue number isn't the current one (it was transferred) | **OLD COPY** | red |
| Event finished | **EVENT ENDED** | grey |
| Already scanned in | **ALREADY USED** | amber |
| Otherwise | **ADMIT**, and the ticket is marked used (`usedAtMillis`) | green |

**Why ask the server if the code is signed?** The signature proves the code is genuine, but not that it's *unused*: two people could show the same screenshot. Only a central record can say "already scanned at 19:42". (A gate could check signatures offline as a fallback.)

**Staff only:** the server refuses scans (403) unless the signed-in account's verified email is in `STAFF_EMAILS`; the app hides the Gate button for everyone else (it asks `GET /me`).

### 4.10 Cancel and refund

- In an open ticket, **Cancel & refund** → a confirmation dialog → `POST /me/tickets/{ref}/cancel`.
- Allowed only for the **owner**, **before kick-off**, and **before the gate scanned it** (`changeableLocked` in `FakeBookingApi` checks all of these; the server is the judge, the buttons only reflect it).
- What happens, in one database transaction (`SqliteBookingStore.cancel`):
  - the ticket is saved as `CANCELLED` with the refunded amount and time (kept as a record, not deleted);
  - its rows in `booked_seats` are deleted, so the seats are **back on sale** instantly (and the live feed tells every phone);
  - the payment's status becomes `REFUNDED`. The sandbox refunds in full, at once; a real processor refunds asynchronously and may charge fees.
- The ticket moves to the **Cancelled** section; its code now scans as CANCELLED.

### 4.11 Ticket transfer

- **Transfer** → type the other person's **email address** → `POST /me/tickets/{ref}/transfer`. The server looks the email up in its `users` table, so the person must have signed in to the app at least once (with a verified email); otherwise the answer is "No TicketBooker account uses this email".
- Same rules as cancelling, plus the recipient can't be you or blank.
- What changes: the booking's owner (in `bookings` and `booked_seats`), the ticket's **issue number** (+1) and `transferredFrom`. The seats turn blue ("yours") on the new owner's phone.
- Because the issue number is part of the signed code, **the sender's old code stops working**: it scans as OLD COPY. This prevents "sell the ticket, keep a screenshot, get in first". For the same reason the answer to a transfer leaves out the new code: only the new owner gets it, from `GET /me/tickets`.
- `transferredFrom` records the sender's email, so the receiver sees "Sent to you by ...".

### 4.12 Stadium models saved on the phone

- The stadium model is about 0.7 MB. Before, every fresh app start downloaded it again.
- Now the server sends it with an **ETag**: a short fingerprint (part of a SHA-256 hash) of the file. The phone saves the model and its ETag in its cache folder (`cache/venue-models/`).
- Next time, the phone asks with `If-None-Match: <saved ETag>`. If the model hasn't changed, the server answers **304 Not Modified** with no body (about 1 ms instead of a download). If it changed (for example after a code update), the server sends the new one.
- **No connection?** The saved copy is used.
- The cache folder is for re-downloadable data; Android may clear it when storage is low, and the app then just downloads again.

### 4.13 The simulated crowd

To make the map feel alive, `FakeBookingApi.startCrowd` acts as other buyers:

- Every 0.6–1.5 s it picks a random free seat and holds it as user `crowd`.
- 8–23 s later it either buys it (65% chance) or lets it go.
- It stops once the event has started.
- Each event date also starts with some seats already sold (`DemoData.initiallyBookedSeatIds`).
- Turn it off with `SIMULATE_CROWD=false`.

### 4.14 Live updates over the WebSocket

- **Server** (`webSocket("/seats/live")` in `BookingRoutes`): on connect it sends a full snapshot of the event's seat claims, then only the **differences** (`diff`) as they happen. It hides other users' hold IDs (`visibleTo`), so one phone can't release another's hold.
- **App** (`RemoteBookingApi.startFeed`): applies each message to a `StateFlow` of claims. If the connection drops, it shows "Reconnecting..." and retries with a growing delay.
- `VenueViewModel.seatStatuses` turns claims into colours. The 3D seats and mini map redraw from that.
- **The website** can't send a sign-in header when it opens a WebSocket (browsers don't allow it), so it sends a `SeatFeedHello` as its first message. `socketUser` checks it exactly like the header, and closes the connection if it's missing, invalid or takes over 10 seconds.

### 4.15 Saving bookings: the database

The server stores everything in SQLite at `server/data/bookings.db` (`SqliteBookingStore`):

| Table | Holds |
|---|---|
| `bookings` | one row per booking: reference, current owner, event, total, time, the full ticket as JSON (including status, issue number, scanned-in time, refund). Cancelled bookings stay as a record. |
| `booked_seats` | one row per sold seat: event, seat, booking reference, user. The key (event, seat) stops a seat being sold twice. |
| `holds` and `held_seats` | active holds and their seats, so they survive a restart until they expire |
| `payments` | every payment attempt and its status (including refunds) |
| `counters` | the next ID counter, so booking references never repeat |

- **WAL mode:** writes are quick and safe if the server crashes.
- **Migrations:** the database records its version (`PRAGMA user_version`, now 2). On start, `migrate()` upgrades older files step by step; version 2 added `payments`.
- **On start**, `load()` reads everything back into `FakeBookingApi`'s memory. The server works from memory and writes each change through to the database. This is why deleting a booking directly in the file needs a server restart.

### 4.16 Stadiums: the demo stadium and imported ones

- **Demo Stadium** (`DemoData`): 8 stands defined by hand, two tiers per side, each with its price.
- **Wembley** (`shared/src/main/resources/venues/wembley.json`): generated by the **OpenStreetMap importer** in `server/osm`.
  1. `OsmImporter` finds the stadium by name and downloads the map shapes around it.
  2. `StadiumAnalysis` finds the pitch, measures how far the seating goes on each side, and turns that into stands.
  3. If it can't tell which mapped field is the stadium's own, or the ground isn't for football or cricket, it stops and says why instead of guessing.
  4. The result is saved as JSON. Map data needs the "© OpenStreetMap contributors" credit, which the app shows.
- **Eden Gardens and Wankhede** (`eden-gardens.json`, `wankhede.json`): cricket grounds from the same importer. It measures the seating outward from the middle of the field every 5 degrees and describes the stands by compass direction. `RingStands` splits each curved stand into blocks turned to face the middle, and `CricketField` draws the oval, pitch, boundary and sight screens. See "Cricket grounds" in the [Reference](REFERENCE.md#cricket-grounds) for the file format.
- **Checked before use:** `VenueCheck` goes through every venue file when the server starts. One with mistakes is left out and logged, and the rest keep working. `./scripts/check-venues.sh` runs the same check by hand.
- **Added to every football stadium** when it loads:
  - `Dugouts.liftMainSide` raises the main side's stands 2.5 m so the front rows see over the team dugouts.
  - `CornerStands.addTo` fills the four corners with angled, widening stands, with stairs and railings separating them from the side stands.

### 4.17 The website

The website (`web/`) does what the app does, in a browser, against the same server: the same accounts, seats and tickets. How to run it: [web/README.md](../web/README.md). How it's put online: [DEPLOY.md](DEPLOY.md).

- **Same layout, written twice.** The browser can't run `shared`, so `venue/layout.ts` repeats the seat positions in TypeScript. A test compares them with positions the Kotlin code wrote out, so the two can't drift apart.
- **The stadium** is the same `.glb` file the app loads. `scene/Stadium.tsx` draws it with Three.js (through React Three Fiber), and only when something changes.
- **Seats and people** (`scene/SeatCrowd.ts`): seats that share a shape are drawn together, one `InstancedMesh` for each shape in each stand. When seats change, stands that look the same as before are skipped.
- **Roofs** always show. Over seats you're choosing from they turn to glass (the app hides them there instead).
- **Lights:** `scene/Glow.tsx` lets very bright things (floodlights, LED boards) spill light. It's off where you choose a seat: yellow light on a booked (red) seat would make it look held (orange).
- **Live seats** (`api/seatFeed.ts`): a snapshot, then changes, as in [4.14](#414-live-updates-over-the-websocket). A dropped connection is retried after 1 second, then more slowly, up to 15 seconds.
- **State:** Redux Toolkit. RTK Query (`api/bookingApi.ts`) talks to the server; `booking/bookingSlice.ts` holds the basket and checkout.
- **Tickets offline:** a service worker (`offline/sw.js`) keeps the site itself, and `tickets/savedTickets.ts` keeps the last ticket list until you sign out.

---

## Part 5: One booking, start to finish

Here's what happens in the code when you hold one seat and pay for it.

1. **You tap a seat** in the stand view. `VenueScreen.onTap` → `pickSeat` finds `opp-lower-R5-S62` → `vm.openSeat(seatId)`: the mode becomes `SeatView` and the camera flies to the seat.
2. **You tap "Hold this seat".** `vm.holdSeat` → `addSeats` → `RemoteBookingApi.holdSeats` → `POST /events/ev-clasico-20261217/holds` with header `Authorization: Bearer <Firebase ID token>` and body `{"seatIds":["opp-lower-R5-S62"]}`.
3. **The server** (`BookingRoutes`) checks the seat ID belongs to this venue and the event hasn't started, then calls `FakeBookingApi.holdSeats`:
   - it takes a lock (a mutex), so two people can't grab the same seat at the same instant;
   - it checks every seat is free; if not → `409 SEAT_UNAVAILABLE`;
   - it creates the hold, sets the deadline, saves it to the `holds` table, and schedules its expiry;
   - it marks the seat HELD in the event's live feed.
4. **Everyone's phones** get a WebSocket message: `opp-lower-R5-S62 → HELD`. On your phone it's your hold, so purple; on others, orange. `SeatModels` rebuilds just that seat's block.
5. **Your basket appears** (`applyHold`) with the timer.
6. **You tap Pay.** `openCheckout` → `POST /holds/{id}/payments` → the server creates a PaymentIntent of €110.
7. **You enter 4242...** `TestCards.tokenize` → `POST /payments/{id}/confirm` with the token. The server re-checks the hold, the gateway approves, and in **one transaction** the booking, its seats and the payment are saved. The seat becomes BOOKED in the feed.
8. **The phone** gets `Succeeded(ticket)`. The panel says "Your seat is booked", the seat turns blue, and the ticket appears in My tickets.

If anything fails in step 7, nothing is saved and the seats stay held until the timer runs out, so you can try another card.

---

## Part 6: Every file explained

Paths are shortened. `app/...` means `app/src/main/java/com/ticket/booker3d/`. `shared/...` and `server/...` mean `<module>/src/main/kotlin/com/ticket/booker3d/`.

### 6.1 Root and build files

| File | What it does |
|---|---|
| `settings.gradle.kts` | Lists the three modules (`app`, `shared`, `server`) and where Gradle downloads libraries from. |
| `build.gradle.kts` | Root build file. Only declares plugins; each module configures itself. |
| `gradle/libs.versions.toml` | **Version catalogue:** one place for every library and its version (Compose, Ktor, SceneView, ZXing, sqlite-jdbc, ...). To upgrade a library, change it here. |
| `gradle.properties` | Gradle settings (memory, AndroidX). |
| `gradle/wrapper/*`, `gradlew`, `gradlew.bat` | The Gradle wrapper: downloads the right Gradle version, so `./gradlew` works on any machine. |
| `gradle/gradle-daemon-jvm.properties` | Which Java version Gradle runs on. |
| `.gitignore` | What git leaves out: build output, IDE files, `local.properties`, keys, the bookings database, logs. |
| `README.md` | Installing and using the app, and a short start for developers. |
| `docs/REFERENCE.md` | Release builds, test cards, settings, venue files, the API and the database. |
| `LICENSE` | MIT licence, plus notes on the OpenStreetMap data and real club names. |
| `docs/PROJECT_GUIDE.md` | This guide. |
| `docs/media/` | Screenshots, `demo.gif` and `demo.mp4` used by the README. |

### 6.2 Scripts (`scripts/`)

| File | What it does |
|---|---|
| `start-server.sh` | Builds the server, starts it in the background, waits until `/health` answers, and prints its address in case a phone needs it typed in. `--install` also builds the app and installs it on a USB-connected phone. `--reset-db` deletes all bookings (after asking). Saves the process ID in `server/run/server.pid` and logs in `server.log` (outside `build/`, so `./gradlew clean` can't lose track of a running server). |
| `stop-server.sh` | Stops the server started by the script, using the saved process ID. |
| `import-osm-stadium.sh` | Runs the OpenStreetMap importer, e.g. `./scripts/import-osm-stadium.sh --name "Wembley Stadium"`. |
| `check-venues.sh` | Checks the venue files and explains any mistakes. Changes nothing; exits with 1 if a venue would be left out. |

### 6.3 The `shared` module

**Build:** `shared/build.gradle.kts` — a plain Kotlin (JVM) library with kotlinx-serialization and coroutines; no Android.

#### `model/` — the basic data types

| File | What it does |
|---|---|
| `Models.kt` | The core types. `Side` (NORTH, SOUTH, EAST, WEST, CORNER). `StandFrame` (a stand's origin and outward direction). `SeatStatus` (the five colours). `Event` (title, subtitle, date, venue, teams, start time). `Venue` (name, stands, map credit). `Stand` (side, tier, size, rows, seats per row, depth and height of the front row, price, frame, spreads, and its generated `seats`). `Seat` (ID, stand, row, number, 3D position). |

#### `geometry/` — where things are in 3D

| File | What it does |
|---|---|
| `Vec3.kt` | A 3D point/direction with maths: add, subtract, scale, dot and cross products, length, normalise, blend (`lerp`), rotate around the vertical. |
| `StadiumGeometry.kt` | The measurements and formulas of the stadium. Pitch size, row depth, rise and seat spacing. `frame(...)` gives a stand's frame; `point(...)` turns along/depth/height into world coordinates. `rowMin`/`rowMax`/`seatsInRow` handle rows that widen (corners). `seatAlong` gives a seat's sideways position. `center`, `surface`, `backWall`, `frontWall` give shapes for drawing and tapping. |
| `BowlGeometry.kt` | Higher-level shapes for building the stadium. `tread` (height of a row's step), `rowFront`/`rowBack`, `local(stand)` (a shortcut to place things in a stand's own frame), `roofQuad` (roof shape), `corners` and `roofs` for the whole venue, `isLong`/`isEnd`, `sameSection` (are two stands the lower and upper tier of the same side?), and `extent` (how far a venue reaches from its middle, used to fit it on screen). |

#### `data/` — rules, catalogue and storage

| File | What it does |
|---|---|
| `BookingApi.kt` | **The contract** for any booking backend (see Part 2): `seatClaims`, `holdSeats`, `releaseSeat`, `releaseHold`, `startPayment`, `pay`, `authenticate`, `activeHold`, `tickets`, `cancelBooking`, `transferTicket`, `scanTicket`. Also the shared types `SeatClaim`, `Hold`, `HoldResult` (Success, SeatUnavailable, TooManySeats), `Ticket` (now with status, issue number, scanned-in time, refund, and its signed `qr`), `TicketStatus`, `TicketSeat`, `TicketActionResult` (Done or Refused with a reason), `ScanResult` (the gate verdict), `BookingException`, and `payWithTestCard` (a shortcut for tests). |
| `FakeBookingApi.kt` | **The booking engine.** Keeps holds, tickets and payments in memory, guarded by one lock so two requests can't clash. Live seat feeds per event (`feed`). Hold expiry (`scheduleExpiry`). Payments (`startPayment`, `pay`, `authenticate`, with the safety checks `problemWithHoldLocked` and settlement `settleLocked`). The simulated crowd (`startCrowd`). Writes every change through a `BookingStore`. `Tickets.describe` builds a ticket from seat IDs using the catalogue. |
| `BookingStore.kt` | The **storage interface** the engine writes to: `load`, `saveHold`, `deleteHold`, `book`, `savePayment`, `saveNextId`. `StoredState` is what's loaded on start. `NoBookingStore` saves nothing (used by tests and by the app's offline mode). The server's SQLite version implements it. |
| `DemoData.kt` | **The catalogue.** The demo stadium's 8 stands. Loads the imported venues from resources. `skippedVenues` lists the ones left out because of mistakes. The event series (El Clásico every 2 days at 21:00; Atlético every 3 days at 18:30; the concert every 3 days at 20:00; the matches at Wembley, Eden Gardens and Wankhede). `events(now)` lists the next date of each; `event(id)` finds any date's event; `initiallyBookedSeatIds` picks the pre-sold seats. |
| `EventSchedule.kt` | **Rolling dates.** `Series` (how often, what time), `Occurrence` (one date). `next` finds the next date that isn't over. `parse` turns an ID like `ev-clasico-20261217` back into its date. `isOver` says if an event has finished (3 h after start). The time zone is settable (the server and tests use it). |
| `VenueCheck.kt` | **The rules for venue files.** `check` reports every mistake at once in plain words: first missing or mistyped fields, then impossible values, then a trial build of the stadium. |
| `VenueCatalogue.kt` | Loads the venues in `index.json` through `VenueCheck`, and refuses venue or event IDs that are already in use. |
| `RingStands.kt` | **Cricket stands.** `expand` splits each curved stand into straight blocks whose ends lie on lines through the middle of the field, so neighbours and tiers join up. |
| `VenueBuilder.kt` | Turns a venue **layout** (`VenueDto`, from JSON) into a full `Venue` with every seat placed. `buildComplete` also adds what the file leaves out: corners and the raised main side for football, the blocks of the ring for cricket. Also converts back to transfer formats (`toDto`) and joins an `EventDto` with its venue (`toEvent`). |
| `CornerStands.kt` | **Adds the corner stands.** For each corner, takes the two side stands meeting there, finds their nearest ends, and builds a diagonal stand between them, with its own frame and widening rows, leaving a 1.3 m aisle (`AISLE`) for stairs. Lower and upper tiers where both sides have them. |
| `Dugouts.kt` | **Team dugouts.** Their size and position (`FRONT`, `BACK`, `HEIGHT`, `CLEARANCE`, `EYE`). `mainSide` finds the main stand's side. `liftMainSide` raises every tier on that side by 2.5 m so the front row can see over the dugout roof. |
| `SeatFinder.kt` | **"Find N together".** `bestTogether` scans each row for runs of N free neighbouring seats and scores them: closer to the middle of the row and nearer the front is better. |

#### `api/` — what goes over the network

| File | What it does |
|---|---|
| `WireFormat.kt` | Every JSON shape the app and server exchange. `Wire.json` (shared JSON settings) and `Wire.USER_HEADER` (`X-User-Id`, used only in development mode). `MeResponse`, `ClaimDeviceRequest`/`ClaimDeviceResponse` (sign-in). `EventDto`, `VenueDto`, `StandDto`, `RingStandDto` (layouts without seats; a ring stand is a curved cricket stand). `VenueFile`, `EventSeed`, `VenueSource` (the format of imported venue files, including where the data came from and its licence). Request/response types: `HoldRequest`, `HoldResponse`, `PayRequest`, `AuthenticateRequest`, `PaymentResponse`, `ErrorResponse`, and the WebSocket messages. |

#### `tickets/` — signed ticket codes

| File | What it does |
|---|---|
| `discovery/Discovery.kt` | How phones find the server: the phone broadcasts a question on UDP port 8080 (`findServers`) and each server answers with its ID, name and port (`DiscoveryResponder`). The address is taken from where the answer came from. |
| `TicketSigner.kt` | Makes and checks the signed ticket code (4.9). `sign(ticket)` builds `TB1|ref|event|issue|signature`; `verify(code)` returns the parts only if the signature matches. Also `newKey`, `random` (for tests and the app's offline mode) and hex conversion for the key file. |

#### `payments/` — the payment sandbox

| File | What it does |
|---|---|
| `Payments.kt` | `PaymentStatus` and `PaymentIntent` (one checkout attempt: amount, seats, status, card label, result). `PaymentResult` (Succeeded, RequiresAction, Declined, HoldExpired, BasketChanged). `TestCards`: the list of test cards, card brand detection, the Luhn check and `tokenize`, which validates a card and returns a token or the field that's wrong. `FakePaymentGateway.charge`: reads the token and approves, declines or asks for confirmation. |

#### `model3d/` — building 3D models

| File | What it does |
|---|---|
| `GlbWriter.kt` | **Writes .glb files** from scratch. `Material` (colour, roughness, metal, glow, transparency). `Geometry` (triangles with flat shading; `face`, `quad`, `box`, `beam`; optional per-vertex colour via `paint`). `ModelBuilder` collects named parts and materials, and `toGlb()` packs them into the binary format: a JSON header describing meshes, then the raw numbers. `linearRgb` converts normal colours to the "linear" colours glTF expects. |
| `StadiumModelBuilder.kt` | **Builds the stadium model**: ground, striped pitch and markings, goals, advertising boards, dugouts with benches and staff, each stand's stepped terrace with front and back walls, corner fillers under the corner stands (`underStand`), stairs and railings (`stairsAndRailings`), roofs, and floodlight masts. For a cricket ground, `CricketField` draws the field instead. The materials list (`M`) defines all colours. |
| `CricketField.kt` | **Draws the cricket field:** mown oval, boundary rope, 30-yard circle, pitch with creases and stumps, sight screens and advertising boards. |
| `SeatModelBuilder.kt` | **Builds a block of seats.** `SeatLook` says what each seat shows: `Status` (coloured seat), `Empty` (plastic seat) or `Person` (shirt, skin tone, variant). Simple mode: one or two boxes per seat. Detailed mode: `bucketSeat` (pan, back, armrests, bracket) and `person` (legs, shoes, body, arms, head, hair, sometimes a scarf, leaning or cheering). One material; colours per vertex. |

#### `resources/venues/`

| File | What it does |
|---|---|
| `index.json` | The list of imported venue files to load. |
| `eden-gardens.json`, `wankhede.json` | Two cricket grounds: oval field and a ring of stands. |
| `wembley.json` | Wembley's layout from OpenStreetMap (stands, sizes, prices), its event seed, and its source and licence notes. |

### 6.4 The `server` module

**Build:** `server/build.gradle.kts` — a Kotlin app using Ktor (Netty engine), WebSockets, kotlinx-serialization, sqlite-jdbc and logback. `installDist` builds the runnable `server/build/install/server/bin/server` that the start script uses.

| File | What it does |
|---|---|
| `server/Application.kt` | **Starts the server.** Reads settings from environment variables (`PORT`, `DB_PATH`, `HOLD_TTL_SECONDS`, `SIMULATE_CROWD`, `TICKET_SIGNING_KEY`, `FIREBASE_PROJECT_ID`, `STAFF_EMAILS`), opens the database, loads or creates the ticket signing key (`signingKey`), creates the `FakeBookingApi` engine with it, picks the sign-in checker (`authenticator()`: Firebase, or development mode when no project is set), and starts Ktor on all network interfaces. `module()` installs JSON, WebSockets (with pings so dead connections are noticed), request logging and error handling (not signed in → 401, bad input → 400). |
| `server/BookingRoutes.kt` | **Every URL the server answers** (listed in 8.4). Works out the caller with `user()` (the configured `Authenticator`, see "Users and sign-in" in Part 3), records them in the users table, and answers `GET /me` and `POST /me/claim-device`. Transfers look up the recipient's email; the gate checks staff. Checks seat IDs exist in the event's venue (`seatIdsByVenue`), refuses holds on started events (410), builds and caches stadium models (with ETags, answering 304 when unchanged), handles ticket cancel, transfer and the gate scan, runs the live seat WebSocket (snapshot then differences, hiding other users' hold IDs), and maps engine results to HTTP codes (201 created, 409 seat taken, 404 not found, 403 not your hold, 410 event started or hold gone, 422 bad request data, ...). |
| `server/WebRoutes.kt` | **Serves the website** at the same address as the API: its files compressed and kept by browsers, and its one page for every other address. |
| `server/auth/Auth.kt` | **Who is calling.** `Authenticator` interface; `FirebaseAuthenticator` checks Firebase ID tokens (signature with Google's public keys from `googleKeys()`, issuer, audience, expiry) with the `java-jwt` and `jwks-rsa` libraries, trusts the email only if `email_verified`, and decides staff from `STAFF_EMAILS`; `DevAuthenticator` trusts `X-User-Id` (tests, development). |
| `server/auth/UserDirectory.kt` | `UserDirectory`: remembers users (uid, verified email) so tickets can be sent by email. `InMemoryUserDirectory` for tests; the real one is the database. |
| `server/db/SqliteBookingStore.kt` | **The database.** Opens SQLite in WAL mode, runs migrations (`migrate`), loads everything on start (`load`), and writes changes: `saveHold`, `deleteHold`, `book` (booking + seats + payment in one transaction), `savePayment`, `saveNextId`, `updateTicket` (new owner or scanned-in time), `cancel` (cancelled ticket + freed seats + refunded payment in one transaction). Also the `users` table (migration 3): `remember` and `uidForEmail`. Small helpers `transaction`, `update` and `query` keep the SQL code short. |
| `venues/CheckVenues.kt` | The program behind `check-venues.sh`. Also checks files that aren't listed in `index.json`. |
| `osm/OsmImporter.kt` | **The OpenStreetMap importer** (a command-line program). Finds a stadium by name (Nominatim search) or by OSM ID, downloads the map data around it (Overpass API, with fallback mirrors, or the OSM API), hands it to `StadiumAnalysis`, and writes a venue JSON file plus its entry in `index.json`. Options: `--name`, `--osm`, `--at`, `--id`, `--display-name`, `--max-rows`, `--out`, `--save-raw`, `--from-raw`, `--debug`. |
| `osm/StadiumAnalysis.kt` | **Turns map shapes into stands.** Picks the stadium's own field (`chooseField`), stopping if it isn't clear which that is, reads whether it's football or cricket (`sportOf`), and works out its orientation (`pitchFrame`). For each side, shoots lines outward to see where seating shapes start and end (`measure`). `plan` turns those measurements into lower and upper tier stands with sensible rows, sizes and prices, plus notes on what it guessed. For cricket, `planRing` does the same all the way round the oval. Includes the geometry helpers it needs (areas, centres, point-in-shape, convex hull). |
| `resources/logback.xml` | Log format and levels for the server. |

### 6.5 The `app` module

**Build:** `app/build.gradle.kts` — the Android app. Sets the backend (`remote` by default, or `-PbookingBackend=fake`) and writes it into `BuildConfig`. A server on the Wi-Fi is found by the app (`ServerFinder`); only the online server's address is built in (`-PonlineServer=`). `targetSdk` is 36 because Android 17 blocks apps targeting 37 from the local network unless the user grants a permission. Release builds are signed with the key named in `keystore.properties`. Enables Compose. Depends on `shared`, SceneView, the Ktor client and ZXing.

**`app/src/main/AndroidManifest.xml`:** declares the app, its activity (`MainActivity`), internet permission, and the network security config. It also lets the scanner library's camera screen follow the phone's orientation. The camera permission comes from that library and is only asked for when the gate scanner opens.

#### Startup and wiring

| File | What it does |
|---|---|
| `MainActivity.kt` | The app's single screen host. Sets up the theme and a simple navigation between the events list, an event's venue screen and My tickets, with the back button handled. |
| `AppGraph.kt` | **Wiring in one place** (a simple service locator). Holds the `account` (Firebase sign-in), `signInRequired`, `currentUserId` (the Firebase uid, or the install's `deviceId` from `files/user-id` without sign-in), `remoteApi`, the HTTP client (which adds the sign-in token to every request), the `BookingApi` (remote or fake, per `BuildConfig`), the `TicketStore` and the `EventRepository`. Every screen gets these from here, so swapping fake for remote is one setting. |

#### `data/` — talking to the server, saving tickets

| File | What it does |
|---|---|
| `EventRepository.kt` | Loads events, events with venues, and stadium models. `RemoteEventRepository` fetches from the server, builds seats on a background thread and caches venues and models in memory. Stadium models are also saved in the phone's cache folder with their ETag and only downloaded again when they change (4.12). `LocalEventRepository` uses `DemoData` directly (for the fake backend). Turns network failures into a clear "Can't reach the server". |
| `Account.kt` | **Sign-in.** Starts Firebase from the values in `BuildConfig` (taken from `google-services.json` at build time), and offers `signInWithGoogle` (Credential Manager), `signInWithEmail`, `signUp` (sets the name, sends the confirmation link, signs out again), `resendConfirmation`, `sendPasswordReset`, `token()` and `signOut`. Only accounts with a confirmed email count as signed in (`usable`). `user` is a StateFlow the app watches. Firebase errors become plain messages ("Wrong email or password."). |
| `RemoteBookingApi.kt` | The **network version of `BookingApi`.** Each function becomes an HTTP call (the client adds `Authorization: Bearer <token>`), and server answers become results (for example 409 → `SeatUnavailable`). `startFeed` runs the live seat WebSocket with automatic reconnect and the `isConnected` flag. `defaultClient` sets up OkHttp with timeouts, JSON and WebSockets, plus an interceptor that fetches the Firebase token before each request. `me()` and `claimDevice()` are the account calls. Payment calls share `paymentCall`; cancel and transfer share `ticketAction`; `scanTicket` calls the gate. |
| `ServerFinder.kt` | **Finds the server.** Uses the remembered server if it still answers, or finds it at its new address; otherwise the only one on the Wi-Fi; with none, the online server, waiting up to 90 seconds for it to wake up; with several, asks the user. Also checks typed addresses. `state` drives the server page and `baseUrl` is where requests go. |
| `TicketStore.kt` | Saves tickets to `files/tickets.json` and reads them back (writes go to a temporary file first, then replace the old one, so a crash can't leave half a file). |

#### `render/` — the 3D view

| File | What it does |
|---|---|
| `StadiumScene.kt` | The **SceneView 3D view** inside Compose. Sets up the Filament engine, night sky, lighting and camera lens to match `Camera`'s field of view. Loads the stadium model once, and one model per seat block (keyed by block ID, so only changed blocks reload). Moves the 3D camera to the current pose every frame. |
| `Camera.kt` | `CameraPose` (eye position and target, with `blend` for smooth flights). `Camera` (turns 3D points into screen positions, matching the 3D view exactly). `CameraRig`: where the camera goes for the overview, a stand (with slide limits) and a seat. The overview fits the whole stadium on screen (`BowlGeometry.extent`), with north up for cricket. |
| `StadiumOverlay.kt` | The **flat layer drawn over the 3D**: price labels (one is enough where labels with the same price would overlap), the highlighted stand's outline, the selected seat marker. `SceneColors` defines the seat status colours. `pickStand` and `pickSeat` match taps to stands and seats. `clipNear` stops shapes behind the camera from drawing wrongly. |
| `SeatModels.kt` | **Keeps seat models up to date** (Part 4.4). `SeatStyle`, the palette of shirts and skin tones, `look()` (what a seat shows), `seatChunks` (splitting stands into blocks), and `rememberSeatModels` (fingerprints each block, rebuilds only changed ones in the background, every 0.3 s at most). |

#### `ui/` — screens and their logic

| File | What it does |
|---|---|
| `EventsViewModels.kt` | `Loadable` (Loading / Ready / Failed), used by every loading screen. `EventListViewModel` loads the event list. `EventLoaderViewModel` loads one event's venue and model, with retry. |
| `EventListScreen.kt` | The **events list**: header, search button and field, event cards (gradient, a football or cricket drawing, chips, date label, countdown, price from), loading skeletons and the error block. `matches()` is the search rule. `EventScreen` loads an event, then shows `VenueScreen`. |
| `EventTime.kt` | Date and time text: `label` ("Today · 21:00 IST"), `countdown` ("Starts in 2h 5m", "Live now"), and `rememberNow` (a clock that ticks every 30 s for Compose). |
| `VenueViewModel.kt` | **The brain of the stadium screen.** Holds `VenueUiState`: view mode, inspected stand, basket, party size, busy flag, messages, last ticket, checkout. Turns the live claims into `seatStatuses` and free-seat counts per stand. Handles every action: open stand or seat, go back, hold, find together, remove, release, the hold timer, checkout steps and payment results. |
| `VenueScreen.kt` | **The stadium screen.** Combines the 3D scene, the overlay, gestures (turn, zoom, slide, look around), taps, smooth camera flights, the mini map, the header, the "Reconnecting" banner, the basket pill, and the bottom panel. The panel changes with the mode (choose a stand / stand info / seats / seat actions / booked) and can be collapsed with a chevron. Also decides which stands get detailed seats and which roofs to hide. |
| `StandMiniMap.kt` | The **"you are here" map** in the stand view: seat dots in their colours, the on-screen frame, tap or drag to jump. Mirrors itself when the stand runs right to left on screen. |
| `CheckoutSheet.kt` | The **test-mode checkout** screen: order summary and timer, card number, expiry and CVC fields with automatic formatting and per-field errors, the Pay button, the "is this you?" verify step, and the list of test cards. |
| `TicketsViewModel.kt` | Loads My tickets (saved copy first, then the server's list, which replaces it), and runs **cancel** and **transfer** with a busy state and result messages. Also holds `ScannerViewModel`, which sends scanned codes to the gate and keeps the verdict. |
| `MyTicketsScreen.kt` | **My tickets**: your signed-in email with Sign out (or the device ID without sign-in), the Gate button for staff only; upcoming tickets, then cancelled, then expired; each card opens to show its seats, its signed QR code, and **Transfer** / **Cancel & refund** (with confirmation dialogs). Shows "Scanned in at …" and "Sent to you by …". `ticketQrPayload` and `QrCode` make the QR image. |
| `ServerScreen.kt` | **The server page**, shown until the app has a server: searching, the list of servers found, a field for typing an address, or continue with saved tickets only. |
| `SignInScreen.kt` | **Sign-in, sign-up and "Confirm your email" pages**, shown until someone signs in. Sign-in: email, password (Show/Hide), Forgot password, Sign in, or Continue with Google. Sign-up: name, email, password twice, checked before sending. |
| `ScannerScreen.kt` | **Gate scanner** for staff: asks for camera permission, opens the QR scanner (ZXing Android Embedded), or takes a typed code; shows the verdict as a big coloured card. |
| `theme/Color.kt`, `Theme.kt`, `Type.kt` | The dark "night stadium" look: colours, the Material 3 colour scheme and text styles. |

#### Resources (`app/src/main/res/`)

| File | What it does |
|---|---|
| `values/strings.xml`, `colors.xml`, `themes.xml` | App name, base colours and the window theme. |
| `drawable/ic_launcher_background.xml`, `ic_launcher_foreground.xml`, `ic_launcher_monochrome.xml`, `mipmap-anydpi-v26/` | The **app icon**: a gold ticket with notched sides and a football pitch seen from above inside it, on the app's navy. Drawn as vectors (sharp at any size); the phone cuts it to its own shape (circle, squircle...). The monochrome version is used for Android 13 themed icons. |
| `mipmap-*/ic_launcher*.webp` | The same icon as images for Android 7 (which has no adaptive icons). `docs/media/icon.png` is a 512 px version for the README. |
| `xml/network_security_config.xml` | Allows plain HTTP to any address, because the server runs on a computer on the same Wi-Fi, without HTTPS, at an address not known in advance. |
| `xml/backup_rules.xml`, `xml/data_extraction_rules.xml` | Android backup settings (defaults). |
| `keepRules/rules.keep` | Code-shrinking rules for release builds. |

---

## Part 7: Tests

Run all 114 with `./gradlew test`. They run on the computer in seconds; no phone needed.

| Test file | What it checks |
|---|---|
| `shared/.../data/FakeBookingApiTest.kt` | Holds are all-or-nothing; two users can't hold the same seat; holds expire; the 6-seat limit; adding to a basket keeps the deadline; payments book seats; expired or changed baskets aren't charged. |
| `shared/.../data/SeatFinderTest.kt` | "Find N together" picks neighbouring free seats near the middle and front. |
| `shared/.../data/CornerStandsTest.kt` | Every football venue gets four corners per tier, inside the bowl, with no seats overlapping; adding corners twice adds nothing. |
| `shared/.../data/EventScheduleTest.kt` | Next dates, IDs like `-20261217`, parsing them back, and expiry 3 h after kick-off. |
| `shared/.../payments/PaymentsTest.kt` | Card checks (Luhn, expiry, CVC), brands, every test card's outcome, safe retries. |
| `shared/.../model3d/GlbTest.kt` | Generated stadium and seat models are valid .glb files; imported venues load; a seat block is one draw call and detail adds triangles. |
| `server/.../server/BookingRoutesTest.kt` | The real HTTP routes and WebSocket: holds, conflicts, payments, errors, cancel, transfer, gate scans, model ETags (304), venues (Wembley has 16 stands; Eden Gardens arrives as cricket blocks). |
| `server/.../server/WebRoutesTest.kt` | The website is served next to the API, and neither gets in the other's way. |
| `server/.../server/E2eServer.kt` | Not a test: the server that the browser tests in `e2e/` run against. |
| `server/.../server/db/PersistenceTest.kt` | Bookings, holds, payments, cancellations, transfers and gate scans survive a server restart; retried payments after a restart aren't charged twice. |
| `shared/.../tickets/TicketLifecycleTest.kt` | Codes verify, and fail if edited, signed with another key or in the old format. A ticket admits once. Cancelling refunds and frees the seats. Transferring moves ownership and turns the old code into an old copy. Used tickets can't be changed. |
| `server/.../osm/StadiumAnalysisTest.kt` | The importer's analysis on sample map shapes: the stadium's own field chosen, sides measured, stands produced; football told from cricket, and a cricket ground measured all the way round. |
| `shared/.../data/RingStandsTest.kt` | Cricket blocks stay in their arc, outside the boundary, and never overlap; tiers line up; mistakes in cricket files are explained. |
| `shared/.../data/VenueCheckTest.kt` | Mistakes in venue files are explained; one bad venue doesn't stop the others; seats whose venue is gone can't be bought for nothing. |
| `app/.../ui/VenueViewModelTest.kt` | The stadium screen logic with the fake backend: modes, back button, holding, basket, timer, checkout steps, declines, verify, expiry during checkout. |
| `app/.../ui/EventTimeTest.kt` | "Today / Tomorrow" labels, IST naming and countdowns. |
| `shared/.../discovery/DiscoveryTest.kt` | A phone finds a running server at the address it answered from; no server gives an empty list; other messages are ignored. |
| `app/.../data/ServerFinderTest.kt` | One server is used without asking, several are offered; the choice is remembered and followed to a new address; another computer can take over; USB and typed addresses; the online server when there's no computer. |
| `app/.../data/RemoteUrlTest.kt` | The live seat connection goes to the right address and port. |
| `app/.../ui/EventSearchTest.kt` | Search ignores case, accents and word order. |
| `ExampleUnitTest.kt`, `ExampleInstrumentedTest.kt` | Android Studio's template examples. |

---

## Part 8: Running, settings and scripts

### 8.1 Everyday use

```bash
./scripts/start-server.sh            # start the server
./scripts/start-server.sh --install  # ...and install the app on a USB-connected phone
./scripts/stop-server.sh             # stop it
./gradlew test                       # run all tests
./gradlew :app:installDebug          # build and install the app
```

The phone and computer must be on the same Wi-Fi. The app finds the server by itself, on whichever computer it runs, in debug and release builds. The README covers phones that can't find the server; the [Reference](REFERENCE.md#release-build) covers making a release build.

To run the server on another computer, copy the project there, plus `app/google-services.json` (it isn't in git; without it the server doesn't check who users are). It needs a JDK; the Android SDK is only needed to build the app. On Windows, run the scripts in Git Bash.

### 8.2 Server settings (environment variables)

| Setting | Default | Meaning |
|---|---|---|
| `PORT` | 8080 | Port to listen on. |
| `DB_PATH` | `server/data/bookings.db` | Database file. |
| `HOLD_TTL_SECONDS` | 120 | How long a hold lasts. |
| `SIMULATE_CROWD` | true | Whether fake buyers hold and buy seats. |
| `FIREBASE_PROJECT_ID` | from `app/google-services.json` | Turns on real sign-in. Empty = development mode (`X-User-Id` trusted). |
| `SERVER_ID` | made once, kept next to the database | How phones recognise this server. Set it on a host without a disk, where the file is lost. |
| `STAFF_EMAILS` | (none) | Comma-separated emails allowed to use the gate scanner, e.g. `STAFF_EMAILS=you@gmail.com`. |
| `TICKET_SIGNING_KEY` | from `server/data/ticket-signing.key` | Key that signs ticket codes. Keep it secret. |
| `WEB_DIR` | (none) | The built website (`web/dist`) to serve next to the API. The Docker image sets it. |
| `REQUIRE_SIGN_IN` | false | `true`: don't start in development mode. The Docker image sets it, because that's what goes on the internet. |

Example: `HOLD_TTL_SECONDS=30 SIMULATE_CROWD=false ./scripts/start-server.sh`.

### 8.3 App build options

| Option | Meaning |
|---|---|
| `-PonlineServer=https://…` | The server used when there's none on the Wi-Fi. Empty (`-PonlineServer=`): only look on the Wi-Fi. |
| `-PbookingBackend=fake` | Run with no server: the booking engine runs inside the app. Example: `./gradlew :app:installDebug -PbookingBackend=fake`. |

### 8.4 Server URLs

| Method and path | What it does |
|---|---|
| `GET /health` | "Is the server up?" |
| `GET /server-info` | Which computer this is (ID, name, port), and the Firebase project whose sign-ins it accepts. The app checks it before connecting; the website uses it to say what's wrong when a sign-in is refused. |
| `GET /events` | Upcoming events. |
| `GET /events/{id}` | One event. |
| `GET /venues/{id}` | A venue's layout (no seats). |
| `GET /venues/{id}/model.glb` | The stadium 3D model, with an ETag; answers 304 if the phone's copy is current. |
| `GET /events/{id}/seats` | Current seat claims (snapshot). |
| `WS /events/{id}/seats/live` | Live seat claims: snapshot, then changes. |
| `POST /events/{id}/holds` | Hold seats (body: seat IDs). |
| `GET /events/{id}/holds/active` | Your current hold for that event. |
| `DELETE /holds/{holdId}` | Release a hold. |
| `DELETE /holds/{holdId}/seats/{seatId}` | Remove one seat from a hold. |
| `POST /holds/{holdId}/payments` | Start checkout (server sets the price). |
| `POST /payments/{id}/confirm` | Pay with a card token. |
| `POST /payments/{id}/authenticate` | Answer the card's verify step. |
| `GET /me` | Who you are: uid, verified email, name, whether you're staff. |
| `POST /me/claim-device` | Move tickets bought under this phone's old device ID into your account (once). |
| `GET /me/tickets` | Your tickets, each with its signed code. |
| `POST /me/tickets/{ref}/cancel` | Cancel and refund a booking. |
| `POST /me/tickets/{ref}/transfer` | Give a ticket to another user (body: `toUserId`, their email address; a user ID only on a server without sign-in). |
| `POST /gate/scan` | Check a scanned code (body: `code`) and mark it used if valid. Staff only. |

Every call except the public reads needs `Authorization: Bearer <Firebase ID token>` (or `X-User-Id` in development mode); otherwise 401.

---

## Part 9: Common changes, and where to make them

| I want to... | Change |
|---|---|
| Change a stand's price | `DemoData.kt` (demo stadium) or the venue JSON in `shared/src/main/resources/venues/`. |
| Add an event | Add a series in `DemoData.seriesDefs` (or an `EventSeed` in a venue JSON). |
| Change how often events repeat or their time | `everyDays` / `time` in the series. |
| Add a stadium | `./scripts/import-osm-stadium.sh --name "Stadium name"`, run `./scripts/check-venues.sh`, then restart the server. |
| Change hold length | `HOLD_TTL_SECONDS` when starting the server. |
| Change the max seats per basket | `MAX_SEATS_PER_HOLD` in `BookingApi.kt`. |
| Add a test card | `TestCards.all` in `Payments.kt` (and its outcome in `FakePaymentGateway`). |
| Change seat colours | `SceneColors` in `StadiumOverlay.kt` and the colours in `SeatModels.kt`. |
| Change the stadium's look | `StadiumModelBuilder.kt` (shapes) and its material list `M` (colours). |
| Change how people look | `person()` in `SeatModelBuilder.kt`; shirt and skin colours in `SeatModels.kt`. |
| Change camera angles | `CameraRig` in `Camera.kt`. |
| Change app colours and fonts | `ui/theme/`. |
| Add a server URL | `BookingRoutes.kt`, its JSON types in `WireFormat.kt`, then the client call in `RemoteBookingApi.kt` and the function in `BookingApi`. |
| Change the database | Add a new step in `SqliteBookingStore.migrate()` (never edit old steps), and bump the version. |
| Delete test bookings | Stop the server, delete rows from `bookings`, `booked_seats` and `payments` for that reference, start it again. Or `./scripts/start-server.sh --reset-db` to clear everything. |

---

## Part 10: Major problems we faced, and how we solved them

These are the real problems hit while building the app, roughly in the order they came up. Each one taught something about the design.

### 10.1 Connecting the phone to the server

| | |
|---|---|
| **Problem** | The phone showed "Can't reach the server". The app pointed at `localhost`, which on a phone means the phone itself, not the computer. Working over USB needed `adb reverse` every time. |
| **Fix** | The server listens on all network interfaces (`0.0.0.0`). At first the build put the computer's Wi-Fi address into the app, which broke whenever the address changed. Now the app asks the Wi-Fi who is running the server and uses whichever computer answers (`Discovery`, `ServerFinder`). Android 17 also blocks apps targeting SDK 37 from the local network, so the app targets 36. Android blocks plain HTTP by default, so `network_security_config.xml` allows it. `start-server.sh` and `stop-server.sh` start and stop the server in the background. |
| **Lesson** | Running `stop-server.sh` gave "command not found": Linux only runs programs from the current folder when you write `./stop-server.sh`. The README now always shows the `./scripts/...` form. Don't build in an address that can change: let the app look for it. |

### 10.2 The camera bobbing when flying between views

| | |
|---|---|
| **Problem** | Tapping a stand or seat made the screen swing up and down before settling. The camera moved in a straight line between two points, which dipped through the stadium, and the distance changed unevenly. |
| **Fix** | `CameraPose.blend` moves the camera around the stadium centre in an arc and changes the distance on a log scale, so the flight is smooth and steady. |

### 10.3 Empty corners, and the problems that came with filling them

| | |
|---|---|
| **Problem 1** | The four corners between stands were empty. |
| **Fix** | `CornerStands` builds a diagonal stand in each corner. This needed the **stand frame** idea (Part 3), because corners aren't aligned with the pitch, so the old "one formula per side" maths no longer worked. |
| **Problem 2** | In lower corner stands the top rows were cut off: the sloped surface filling the corner was steeper than the seats, so the back rows sank into it. |
| **Fix** | The filler now follows the corner stand's own steps, 0.6 m below them (`underStand`). |
| **Problem 3** | Every corner row had the same number of seats, but a corner is a wedge, so the back rows had big empty gaps at both ends. |
| **Fix** | Rows now get wider towards the back (`spreadMin`, `spreadMax`, `seatsInRow`). Stairs and railings separate corners from side stands. |
| **Problem 4** | Corner seats in the back row were too small to tap. |
| **Fix** | The tap area became 24 dp around the finger, whatever the seat's size on screen. |

### 10.4 Long stands couldn't be fully reached

| | |
|---|---|
| **Problem** | The North and South stands are about 100 m long. Opening one showed only the middle; seats at the ends couldn't be selected. |
| **Fix** | Sideways dragging slides the camera along the stand, and a mini map shows where you are and lets you jump. A detail: for some stands "along" runs right-to-left on screen, so `alongRunsRight()` flips the drag direction to follow the finger. |

### 10.5 Dugouts blocking the front rows

| | |
|---|---|
| **Problem** | After adding team dugouts beside the pitch, the seat view from the main stand's front rows looked straight into the dugout roofs. |
| **Fix** | `Dugouts.liftMainSide` raises every tier on that side by 2.5 m, worked out from the dugout height, a clearance and eye height, so the front row sees over them. Real stadiums do the same. |

### 10.6 Two phones both showing "your hold"

| | |
|---|---|
| **Problem** | Holding a seat on one phone showed it as purple "your hold" on a second phone too, instead of orange "held". Every install used the same user ID, `"me"`, so the server thought both phones were the same person. |
| **Fix** | Each install creates its own random ID (`device-xxxxxxxx`) on first launch (`AppGraph.currentUserId`). |
| **Lesson** | This showed why real login was needed: the server must know *who* is asking, and a header anyone can type proves nothing. Firebase sign-in has since replaced it (see "Users and sign-in"). |

### 10.6b Adding login without breaking anything

| | |
|---|---|
| **Problem** | Login touches every request, every test, and the tickets people already had. Google's usual Gradle plugin for Firebase also fails the build when `google-services.json` is missing, and that file must not go on GitHub. |
| **Fix** | The build reads the few values it needs from `google-services.json` itself (`firebaseConfig` in `app/build.gradle.kts`) and the app starts Firebase by hand, so the project still builds without the file. The server has two checkers behind one interface: Firebase tokens for real use, the old header for tests. Tickets under the old device ID move to the account on first sign-in. |
| **Lesson** | Put a seam (an interface) where the rules change, and plan how existing data moves across. |

### 10.7 Fixed, random event dates

| | |
|---|---|
| **Problem** | Events had made-up dates that went stale. Once a date passed, the app still showed it. |
| **Fix** | `EventSchedule`: every event repeats (every 2 or 3 days); the app always shows the next date; each date has its own ID so bookings don't mix; tickets expire 3 hours after kick-off. |
| **Problem 2** | Android printed India's time zone as "GMT+05:30" instead of "IST". |
| **Fix** | `EventTime` maps known zones (IST, GMT/BST) to their short names by hand. |

### 10.8 Updating seats was slow and wasteful

| | |
|---|---|
| **Problem** | Each stand's seats were one 3D model. One seat changing colour rebuilt and reloaded the whole stand (up to 2,480 seats), so updates were paced to once every 1.2 s. More realistic seats and people would have made this worse. |
| **Fix** | Stands are split into blocks of about 190 seats; only changed blocks are rebuilt. Colours are stored per vertex, so each block is one draw call. Updates now check every 0.3 s. Detailed seats and people are built only for the stand you're in. |
| **Why not one object per seat?** | 20,000+ separate objects would cost more to draw than they save in rebuilds. Blocks are the balance. |
| **Bug found by the tests** | The new colour list started with room for 0 numbers and grew by doubling, and 0 × 2 = 0, so it crashed when the first colour was added. A failing test caught it before it reached the phone. |

### 10.9 Smaller issues worth knowing

- **3D lighting:** the glass ends of the dugouts looked wrong because their surface direction (normal) pointed up instead of sideways. Lighting depends on normals being right.
- **SceneView scale:** models must always be given an explicit `Scale(1f, 1f, 1f)`, or SceneView resizes them to fit.
- **Payments edge cases:** what if the hold expires during payment, the basket changes during checkout, or "pay" is sent twice? Each case got its own check and test (Part 4.7).
- **Editing the database by hand:** the server keeps everything in memory and only reads the database at start, so deleting a booking from the file needs a server restart.
- **Pushing to GitHub:** `git push` from the assistant's prompt can't ask for a password, so it must be run in a normal terminal.

---

## Part 11: Problems we would face at large scale

Today the app is built for one server, a handful of phones, and stadiums of about 11,000–22,000 seats. A real ticketing service sees something very different: a big match going on sale can bring **hundreds of thousands of people in the same minute**, all wanting the same few thousand good seats. Here's what would break, and why.

### 11.1 The server

| Problem | Why it happens here |
|---|---|
| **Only one server can run** | All holds, seat states and payments live in the memory of one `FakeBookingApi`. A second server would have its own separate memory, so two people could hold the same seat on different servers. |
| **One lock for everything** | A single mutex guards all events. Requests for different matches wait for each other. Fine for a few users; a queue at thousands per second. |
| **Memory grows forever** | Every ticket and payment is kept in memory. With millions of bookings the server would run out of memory, and loading them all at start would take minutes. |
| **Restart = downtime** | Any update means stopping the one server; everyone loses their connection and timers. |
| **Hold timers in memory** | Each hold has a timer coroutine on that server. If the server dies, the timers die with it (they're reloaded at restart, but nobody frees seats while it's down). |

### 11.2 The database

| Problem | Why it happens here |
|---|---|
| **SQLite allows one writer at a time** | Perfect for one server, but it can't be shared by many servers and becomes the bottleneck during a sale rush. |
| **Single file, no backups or replicas** | If the disk fails, all bookings are lost. |
| **No history or audit trail** | Deleted or changed bookings leave no record, which real businesses (and accountants) need. |

### 11.3 Live seat updates (WebSockets)

| Problem | Why it happens here |
|---|---|
| **Fan-out** | Every seat change is sent to everyone watching that event. With 100,000 people watching and hundreds of changes per second, that's tens of millions of messages per second. |
| **Full snapshot on every connect** | Each new connection gets every claim for the event. During a rush, reconnect storms (for example after a network blip) send that snapshot to everyone at once. |
| **Connections are tied to one server** | A WebSocket lives on the server it connected to. With many servers, a change on one must reach watchers on all the others. |

### 11.4 The sale rush itself

| Problem | Why it matters |
|---|---|
| **Everyone wants the same seats** | Thousands tap the same best seats at once; almost all get "seat taken". The experience feels broken even though the system is correct. |
| **Bots and scalpers** | Scripts can hold seats faster than people and block them with repeated holds (a hold costs nothing). Today any client can send any user ID. |
| **Hold abuse** | One user could hold seats on many fake IDs and never pay, keeping seats off sale. |
| **Unfairness** | Whoever's network is fastest wins; there's no queue. |

### 11.5 The phone

| Problem | Why it matters |
|---|---|
| **Bigger stadiums** | A 90,000-seat stadium means 4–8× more seat blocks, more memory and slower start-up on cheap phones. Detailed people are only safe because they're limited to one stand. |
| **Download size** | The stadium model is downloaded on each fresh app start (cached only in memory). Many users × large models = big bandwidth bills. |
| **Old and weak phones** | 3D is heavy. Low-end phones (like the TECNO test phone) may stutter or run out of memory. |
| **Battery** | A live WebSocket and constant 3D drawing drain the battery if left open. |

### 11.6 Money, trust and the law

| Problem | Why it matters |
|---|---|
| **Payments** | The sandbox can't take real money. Real payments are asynchronous: banks confirm later (webhooks), payments fail halfway, refunds and chargebacks happen. |
| **The gate and the key** | Codes are signed, but any user can call the gate today, and the signing key is one file on one server. At scale the key belongs in a key-management service, with rotation. |
| **Plain HTTP** | Everything travels unencrypted, including user IDs. |
| **Personal data** | Real users bring privacy laws (GDPR in Europe, the DPDP Act in India): consent, data export and deletion. |
| **Names and data rights** | Real club, league and stadium names need permission; real stadium seating plans usually come from the venue under contract. |

### 11.7 Operations

| Problem | Why it matters |
|---|---|
| **No monitoring** | Nobody would know the server is slow or down until users complain. |
| **No admin tools** | Adding an event, changing prices or refunding a ticket means editing code or the database by hand. |
| **Clocks** | Hold timers use the server's clock and the phone's countdown uses the phone's. They're kept close by sending "seconds left", but large systems need careful time handling across servers. |

---

## Part 12: What's left to build for large scale

Grouped from "needed before any real user" to "needed for very large events". Each item says what it is and why.

### 12.1 Needed before any real launch

1. **Login: done** (Google and email/password with Firebase; see "Users and sign-in"). Still to add: limits per person (for example 6 tickets per account per event), account deletion, and staff roles kept in a database instead of `STAFF_EMAILS`.
2. **Real payments.** A provider such as Stripe or Razorpay. The flow already matches theirs (server-side pricing, card tokens, 3-D Secure step, safe retries). Still to add: **webhooks** (the provider tells the server when a payment really completed), refunds, and handling payments that finish after the hold expired.
3. **HTTPS and hosting.** The Docker image and [DEPLOY.md](DEPLOY.md) put the server on a cloud host with HTTPS. Still to do: remove the plain-HTTP exceptions from the app.
4. **Gate: done** (signed codes, scanner, staff only). A rotating or time-based code would also stop live screenshots being passed around.
5. **Refund rules.** Cancel, refund and transfer are done (4.10, 4.11); real ones need deadlines, fees and the provider's asynchronous refunds.
6. **Admin panel.** A web page to create events, set prices per stand, see sales, block seats (for example for cameras), and issue refunds.
7. **Privacy and terms.** Privacy policy, consent, account deletion.
8. **Licensed names and venue data**, or fictional ones.

### 12.2 Needed to run more than one server

1. **Move state out of memory.** Seat claims and holds go into a shared, fast store (for example **Redis**) or straight into the database, so any server can handle any request.
2. **A real database.** **PostgreSQL** (or similar) with a unique rule on (event, seat) so a seat can never be sold twice, even with many servers. Holds become rows with an expiry time; a background job (or Redis key expiry) frees expired ones.
3. **Locking per seat, not per everything.** Use database transactions or Redis atomic operations on just the seats involved, so different events and stands never wait for each other.
4. **Shared live updates.** When a seat changes on one server, publish it on a message channel (Redis Pub/Sub, NATS or Kafka); every server forwards it to its own WebSocket watchers.
5. **Stateless servers behind a load balancer**, so servers can be added, removed or updated without downtime.
6. **Backups and replicas** of the database.

### 12.3 Needed for big on-sales (hundreds of thousands of users)

1. **Virtual waiting room.** Put everyone in a queue when tickets go on sale and let people in at a steady rate. Fair, and protects the servers. (This is what big ticket sellers do.)
2. **Rate limits and bot protection.** Limit holds per user and per device; use CAPTCHAs or device checks when traffic looks automated; limit tickets per person per event.
3. **Smarter live updates.**
   - Send changes in batches (for example every 250 ms) instead of one message per seat.
   - Send each phone updates only for the stand it's looking at, and summaries ("312 free") for the rest.
   - Send compact snapshots (for example a bitmap of seat states) instead of JSON per seat.
4. **"Best available" by default.** Offer the system's pick (like `SeatFinder`) first, so fewer people fight over the same seat; picking exact seats becomes optional.
5. **Shorter holds during rushes,** and one active hold per account.
6. **CDN for 3D models.** Serve stadium models and layouts from a content delivery network and save them on the phone, so they download once.
7. **Load testing.** Simulate the rush (the crowd simulator is a tiny start) with tools like k6 or Gatling before a big sale.

### 12.4 Needed for quality and growth

1. **Monitoring and alerts:** logs, metrics (requests, errors, hold-to-purchase rate), tracing, alerts.
2. **Automated builds and releases (CI/CD):** GitHub Actions runs the tests on every change (`.github/workflows/ci.yml`), and Render puts `main` online. Still to do: build and release the app.
3. **Phone performance tiers:** fewer details on weak phones, and seat blocks drawn only when visible.
4. **Saved downloads:** done for stadium models (4.12); venue layouts could be saved the same way, so events open fully offline.
5. **Notifications:** booking confirmations by email, reminders before kick-off.
6. **More platforms:** iOS (the `shared` module could become Kotlin Multiplatform) and web.
7. **Accessibility:** screen-reader descriptions, larger tap targets, wheelchair-space booking.
8. **Languages and currencies.**
9. **Pricing features:** child and concession tickets, dynamic pricing, discount codes, season tickets.
10. **Analytics:** which stands sell first, where people drop out of checkout.

### 12.5 Summary table

| Area | Today | For large scale |
|---|---|---|
| Users | Firebase sign-in, tokens checked on every request | The same, plus per-person limits and bot checks |
| Payments | Sandbox | Stripe/Razorpay with webhooks and refunds |
| Server | One process, state in memory | Many stateless servers behind a load balancer |
| Seat locking | One mutex in memory | Per-seat locks in PostgreSQL / Redis |
| Database | SQLite file | PostgreSQL with replicas and backups |
| Live updates | One WebSocket per phone, per-seat messages | Pub/Sub between servers, batched and filtered updates |
| Rush handling | None | Waiting room, rate limits, bot checks |
| Tickets | Signed QR, gate scanner, cancel, transfer; any user can scan | Staff-only scanning, key management, refund rules |
| 3D assets | Saved on the phone, re-downloaded only when changed | Also served from a CDN |
| Network | Plain HTTP on Wi-Fi | HTTPS on a cloud host |
| Operations | Logs file | Monitoring, alerts, CI/CD, admin panel |

---

## Part 13: Questions you might be asked, with answers

**Q1. What does the app do, in one sentence?**
It lets you book stadium seats in 3D: see the stadium, pick a stand, see the view from any seat, hold seats and pay, and get a QR ticket.

**Q2. Why build the stadium in 3D instead of a flat seat map?**
People mainly want to know "what will I see from here?". A 3D view answers that directly with the seat view, and also makes stands and prices easier to understand at a glance.

**Q3. What's the tech stack?**
Android in Kotlin with Jetpack Compose (screens) and SceneView/Filament (3D). The backend is Kotlin with Ktor and SQLite. A `shared` Kotlin module holds the data types, booking rules, stadium geometry and 3D model generation used by both.

**Q4. Why is there a `shared` module?**
So the app and server use exactly the same code for seat IDs, stadium layout and data formats. It can't drift apart, and it's tested quickly on the computer.

**Q5. Where do the 3D models come from?**
They're generated by code (`StadiumModelBuilder`, `SeatModelBuilder`) and written as standard .glb files by our own small writer (`GlbWriter`). No artist or 3D tool was used. The server builds the stadium once per venue; the phone builds the seats because their colours change.

**Q6. How do you stop two people buying the same seat?**
The server is the only one that decides. Holding seats happens under a lock and is all-or-nothing: if any seat is taken, the whole request is refused with "seat taken". The database also has a rule that a seat can only appear once per event, as a second safety net.

**Q7. What is a "hold", and why is it needed?**
It reserves seats for a short time (2 minutes by default) while you pay, so nobody takes them mid-checkout. If you don't pay in time, the server frees them automatically, even if your phone is off.

**Q8. How do other phones see changes instantly?**
Each phone opens a WebSocket for the event. The server sends a full snapshot first and then only changes. If the connection drops, the app shows "Reconnecting" and retries.

**Q9. Why not one 3D object per seat, so only that seat updates?**
20,000+ objects would make drawing much slower. Instead, seats are grouped into blocks of about 190; when a seat changes, only its block is rebuilt. Colours are stored per vertex so each block is a single draw call.

**Q10. How do payments work? Is real money involved?**
No real money. It copies a real processor's flow: the server prices the order, the phone turns the card into a token, the server charges the token, some cards ask for confirmation (like 3-D Secure), and retries never charge twice. Test cards decide the outcome; real card numbers are refused.

**Q11. Why does the server set the price, not the app?**
Anything the app sends can be changed by a modified app. The server takes the seat list from the hold and uses its own prices.

**Q12. What happens if the hold expires during payment?**
The server checks the hold right before charging. If it has expired, or the basket changed, it doesn't charge and tells the app.

**Q13. Is there a login? How do you tell users apart?**
Yes: Firebase Authentication, with Google or email and password. The app sends a Firebase ID token with every request, and the server checks its signature with Google's public keys, so the user ID can't be faked. (Before login, each install had a random ID; those tickets move to the account on first sign-in.)

**Q14. What happens if the server restarts?**
Bookings, payments and open holds are saved in SQLite and reloaded on start. Holds keep their original deadlines; ones that expired while the server was down are dropped. Tests check this.

**Q15. Do tickets work offline?**
Yes. Tickets are saved on the phone after loading, and the QR code is generated on the phone, so My tickets works without a connection.

**Q16. How are event dates handled?**
Each event repeats every 2 or 3 days at a fixed time. The app shows the next date that hasn't finished; tickets expire 3 hours after kick-off. Each date has its own ID, so bookings for different dates never mix.

**Q17. Where do the Wembley, Eden Gardens and Wankhede layouts come from?**
From OpenStreetMap. The importer downloads the map shapes around the stadium, finds the pitch and seating areas, and turns them into stands. The data is under the ODbL licence, so the app credits OpenStreetMap. Row counts are capped at 20 per tier and prices are made up, so the seat numbers are below the real capacity (Eden Gardens has 25,169 seats here, Wankhede 9,739).

**Q18. Can the app run without the server?**
Yes, build it with `-PbookingBackend=fake`: the same booking engine runs inside the app, with no live sharing between phones.

**Q19. How is the project tested?**
114 automated tests: booking rules, payments, the database surviving restarts, the HTTP routes and WebSocket, the stadium importer, 3D model validity, and the stadium screen's logic. Features were also checked by hand on two phones.

**Q20. What was the hardest problem?**
Good candidates: smooth camera flights, corner stands (needing a general "stand frame" for angled stands and wedge-shaped rows), and fast seat updates (blocks plus vertex colours). Part 10 has the details.

**Q21. What would break first if millions of people used it?**
The single server with everything in memory and one lock, and the SQLite database's single writer. Then WebSocket fan-out during a sale rush. Part 11 explains each.

**Q22. How would you scale it?**
Real payments; stateless servers behind a load balancer; PostgreSQL with per-seat locking and Redis for holds; Pub/Sub for live updates with batching; a virtual waiting room and bot protection for on-sales; a CDN for 3D models. Part 12 lists everything.

**Q23. Why MVVM and StateFlow?**
The ViewModel holds screen state and logic, survives screen rotation, and can be tested without a phone (most `VenueViewModelTest` tests run on the computer). StateFlow lets screens redraw automatically when state changes.

**Q24. How does tapping a seat in 3D work?**
The same camera maths used for drawing (`Camera.project`) turns each seat's 3D position into a screen position. The app picks the nearest seat within 24 dp of your finger. Stands use the projected outline instead.

**Q25. What are the security weaknesses today?**
Trusted user IDs, plain HTTP, a gate anyone can call, and no rate limits. QR codes are signed, so they can't be forged. All are known and listed in Part 12.1.

**Q26. Why SQLite and not a bigger database?**
It needs no separate setup, is fast and reliable for one server, and is enough to prove bookings survive restarts. The storage is behind an interface (`BookingStore`), so switching to PostgreSQL later only means writing a new implementation.

**Q27. How would you add a new stadium?**
Run `./scripts/import-osm-stadium.sh --name "Stadium name"`, compare the result with the official seating plan, run `./scripts/check-venues.sh`, and restart the server. Or add a layout by hand in `DemoData`.

**Q28. How much of the code is shared between app and server?**
All the rules and data: the booking engine, data types, geometry, schedule, payments sandbox and 3D model generation. The app adds screens and networking; the server adds routes, the database and the importer.

**Q29. How do you stop fake or copied tickets?**
Codes are signed with a key only the server has (HMAC-SHA256), so made-up or edited codes fail. Copies of a real code are caught at the gate: the server records the first scan, so the second shows ALREADY USED. After a transfer, the old owner's copy has an old issue number and shows OLD COPY.

**Q30. What happens to the seats when a booking is cancelled?**
They're freed in the same database transaction that marks the booking cancelled and the payment refunded, and the live feed shows them as free on every phone at once.

**Q31. Why does the phone ask "has the model changed?" instead of just keeping it forever?**
The stadium model is generated by the server's code, which can change. The ETag check costs about a millisecond and no download, and guarantees the phone never shows an outdated stadium.

**Q32. How does the server know a request really comes from the signed-in user?**
The app sends a Firebase ID token, which Google signs. The server checks the signature against Google's public keys, and checks the project and expiry date. Changing even one letter breaks the signature, and only Google can make new ones.

**Q33. Why must an email be confirmed before it counts?**
Anyone can type any email when signing up. If unconfirmed emails counted, someone could sign up as a friend's address and receive the tickets meant for them, or claim a staff email. So the server uses an email only when Firebase says it is verified.

**Q34. Does Firebase login cost money?**
Not at this project's scale. Google and email/password sign-in are free on Firebase's free (Spark) plan, including the confirmation and password-reset emails (which have a daily sending limit). Phone-number (SMS) sign-in is what costs money, and a much larger user count can need the paid plan. Our server checks tokens itself with Google's public keys, which is free.

---

## Glossary

| Term | Meaning |
|---|---|
| **Atomic** | All or nothing: either every step happens or none does. |
| **Claim** | The server's record that a seat is HELD or BOOKED by someone. |
| **Compose** | Jetpack Compose, Android's modern way to build screens in Kotlin code. |
| **Coroutine** | Kotlin's lightweight way to run work in the background without freezing the screen. |
| **Draw call** | One instruction to the graphics chip to draw a batch of triangles. Fewer is faster. |
| **DTO** | "Data transfer object": the plain shape of data sent over the network. |
| **Filament / SceneView** | Google's 3D rendering engine, and the Android library that puts it in Compose. |
| **.glb / glTF** | Standard 3D model file format. |
| **Hold** | A temporary reservation of seats while you pay. |
| **Ktor** | A Kotlin library for web servers and HTTP clients. |
| **Luhn check** | A simple checksum that every real card number passes; catches typos. |
| **Migration** | A step that upgrades the database's structure to a newer version. |
| **Mutex** | A lock that lets only one piece of code change shared data at a time. |
| **MVVM** | Model–View–ViewModel: the app's layering (Part 2). |
| **PaymentIntent** | One checkout attempt, tracked from start to success or failure. |
| **REST** | Ordinary request/response web calls (GET, POST, DELETE). |
| **StateFlow** | A value that screens can watch; when it changes, they redraw. |
| **Token** | A stand-in for card details, safe to send to the server. |
| **Vertex colour** | A colour stored on each corner of a 3D shape instead of in a separate material. |
| **ViewModel** | Holds a screen's state and logic; survives screen rotation. |
| **WAL** | SQLite's "write-ahead log" mode: faster, crash-safe writes. |
| **WebSocket** | A connection that stays open so the server can push updates at any time. |
