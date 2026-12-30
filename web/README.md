# TicketBooker Web

The booking site: pick an event, explore the stadium in 3D, see the pitch from any seat, and watch seats sell live. It uses the same Ktor server as the Android app.

**Stack:** TypeScript · React · Redux Toolkit (RTK Query) · three.js with React Three Fiber · React Router · Tailwind CSS · Vite · Vitest

**So far:** sign-in, the 3D stadium with live seats, holding up to 6 seats, paying with a test card, and tickets with QR codes that can be cancelled or sent to a friend. To put it online, see [docs/DEPLOY.md](../docs/DEPLOY.md).

## Run it

You need Node 22+ and a JDK (17+).

### With sign-in, like the Android app

The site uses the same Firebase project as the app, so the same account sees the same seats in both. Once, in the [Firebase console](https://console.firebase.google.com):

1. **Project settings → Your apps → Add app → Web.** It shows a `firebaseConfig` with the values for step 4.
2. **Authentication → Sign-in method:** Google and Email/Password should be on already. Turn on **Anonymous** for "Continue as guest".
3. **Authentication → Settings → Authorized domains:** make sure `localhost` is listed.
4. Create `web/.env.local` (Git ignores it):

   ```
   VITE_FIREBASE_API_KEY=the apiKey
   VITE_FIREBASE_PROJECT_ID=the projectId
   ```

Then, from the repository's root, with `app/google-services.json` in place:

```bash
./scripts/start-server.sh
cd web
npm install
npm run dev          # then open the address it prints
```

### Without Firebase

Leave out `web/.env.local`, and start the server with `./scripts/start-server.sh --no-sign-in`. Every browser is then its own user. That server believes whoever you say you are, so it keeps its own database and must never be put on the internet.

If the server runs somewhere else: `TICKETBOOKER_SERVER=http://localhost:9000 npm run dev`.

## Check it

```bash
npm run typecheck && npm run lint && npm test && npm run build
```

The browser tests are in [e2e/](../e2e/README.md). GitHub runs all of it on every pull request.

## Where things are

| Folder | What's in it |
|---|---|
| `src/api/` | The server's JSON, the queries, and the live seat feed (WebSocket, with reconnecting) |
| `src/account/` | Sign-in with Firebase, and telling the server who's asking |
| `src/booking/` | The basket, checkout and test cards; the rules are in `bookingSlice.ts` |
| `src/tickets/` | My tickets: QR codes, cancelling and sending to a friend |
| `src/venue/` | Turns a venue's layout into seats, and finds seats side by side |
| `src/scene/` | The 3D view: camera, seats and people, picking |
| `src/pages/` | The event list, and the stadium with its panel |

## Worth knowing

- **Seats must match Kotlin's exactly.** The server sends a layout of a few KB, not thousands of seats, and each client works out the seats itself. Kotlin does that in 32-bit floats, so `layout.ts` rounds every step the same way. `seats.test.ts` compares all seats of all venues with `__fixtures__/seats.json`, which the server's `WebSeatFixtureTest` writes. After changing a venue or the layout rules, refresh it from the repository's root:

  ```bash
  UPDATE_WEB_FIXTURE=true ./gradlew :server:test --tests '*WebSeatFixtureTest' --rerun
  ```

- **Browsers can't set headers on a WebSocket,** so the site says who it is in its first message (`SeatFeedHello`). The Android app still uses a header.
- **Paying is safe to retry.** A lost connection sends the same payment again, and the server charges it once. Card numbers never leave the page: it sends a token, and only the sandbox's test cards work.
- **The basket follows the server.** If the live seats and the basket disagree for a second, say because you added a seat on your phone, the site asks the server for the current hold.
- **Tickets open without a connection.** The browser keeps the site's files (`offline/sw.js`) and your last list of tickets (`savedTickets.ts`) until you sign out. Only in a built site: `npm run dev` has no service worker.
- **Guests** are Firebase anonymous users. The server treats them like anyone else, but nobody can sign back in as one.
- **It draws only when something changes,** and each stand's seats are a handful of instanced meshes, redrawn only when a seat in that stand changes.
- **The address says what's on screen** (`?stand=…`, `?seat=…`), so links to a seat and the back button work.
