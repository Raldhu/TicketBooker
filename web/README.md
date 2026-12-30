# TicketBooker Web

The booking site: pick an event, explore the stadium in 3D, see the pitch from any seat, and watch seats sell live. It uses the same Ktor server as the Android app.

**Stack:** TypeScript · React · Redux Toolkit (RTK Query) · three.js with React Three Fiber · React Router · Tailwind CSS · Vite · Vitest

**So far:** events, the 3D stadium, live seats and the view from every seat. **Next:** holding seats and paying, then sign-in and tickets.

## Run it

You need Node 22+ and a JDK (17+). From the repository's root:

```bash
./scripts/start-server.sh --no-sign-in   # the booking server, on port 8080
cd web
npm install
npm run dev                              # then open the address it prints
```

`--no-sign-in` is needed because the site has no sign-in yet. That server believes whoever you say you are, so it keeps its own database and must never be put on the internet.

If the server runs somewhere else: `TICKETBOOKER_SERVER=http://localhost:9000 npm run dev`.

## Check it

```bash
npm run typecheck && npm run lint && npm test && npm run build
```

## Where things are

| Folder | What's in it |
|---|---|
| `src/api/` | The server's JSON, the queries, and the live seat feed (WebSocket, with reconnecting) |
| `src/venue/` | Turns a venue's layout into seats |
| `src/scene/` | The 3D view: camera, seats and people, picking |
| `src/pages/` | The event list, and the stadium with its panel |

## Worth knowing

- **Seats must match Kotlin's exactly.** The server sends a layout of a few KB, not thousands of seats, and each client works out the seats itself. Kotlin does that in 32-bit floats, so `layout.ts` rounds every step the same way. `seats.test.ts` compares all seats of all venues with `__fixtures__/seats.json`, which the server's `WebSeatFixtureTest` writes. After changing a venue or the layout rules, refresh it from the repository's root:

  ```bash
  UPDATE_WEB_FIXTURE=true ./gradlew :server:test --tests '*WebSeatFixtureTest' --rerun
  ```

- **Browsers can't set headers on a WebSocket,** so the site says who it is in its first message (`SeatFeedHello`). The Android app still uses a header.
- **It draws only when something changes,** and each stand's seats are a handful of instanced meshes, redrawn only when a seat in that stand changes.
- **The address says what's on screen** (`?stand=…`, `?seat=…`), so links to a seat and the back button work.
