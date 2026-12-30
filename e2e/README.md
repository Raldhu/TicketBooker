# Browser tests

[Playwright](https://playwright.dev) opens the real website in Chrome and does what people do: sign in, look around the 3D stadium, hold seats, pay, and show a ticket at the gate. The QR code is read from the screen, like a scanner does.

```bash
(cd ../web && npm install)
npm install
npx playwright install chromium    # once; or use your own Chrome: PLAYWRIGHT_CHANNEL=chrome npm test
npm test
```

You need Node 22+ and a JDK (17+). Nothing touches your bookings or your Firebase project:

- **Server:** `E2eServer.kt`, the real server with bookings kept in memory. It's test code, so it can't end up in a release.
- **Sign-in:** the Firebase Auth emulator, which runs on this computer.

`npm test` builds the website and the server first. To rerun one test without that: `npx playwright test -g "phone"`. After a failure, `npx playwright show-trace test-results/…/trace.zip` replays it step by step.
