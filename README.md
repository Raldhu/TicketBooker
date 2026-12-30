<p align="center"><img src="docs/media/icon.png" alt="TicketBooker icon: a gold ticket with a football pitch inside" width="96"></p>

# TicketBooker

**Book stadium seats in 3D.** Pick an event, see the stadium from above, tap a stand for its prices and free seats, zoom in, check the view from any seat, hold seats in a basket, pay (test mode) and get a ticket with a QR code. Android app (Jetpack Compose + SceneView) and website (React + Three.js) with a Kotlin/Ktor backend.

**[Try it in your browser](https://ticketbooker-y7uj.onrender.com)**, without installing anything. The first visit can take about a minute, because the free server sleeps when nobody uses it.

<p align="center">
  <img src="docs/media/demo.gif" alt="Opening an event, choosing a stand, sliding along it and checking the view from a seat" width="270">
</p>

<p align="center"><sub>Higher-quality clip: <a href="docs/media/demo.mp4">demo.mp4</a></sub></p>

| Stadium | View from a seat | Checkout (test mode) | My tickets |
|:---:|:---:|:---:|:---:|
| <img src="docs/media/02-overview.png" width="200"> | <img src="docs/media/05-seat-view.png" width="200"> | <img src="docs/media/07-checkout.png" width="200"> | <img src="docs/media/09-my-tickets.png" width="200"> |

### Features

- **3D stadiums** for football and cricket, with the view from every seat
- **Live seat map** that updates as other people book
- **Basket** of up to 6 seats with a hold timer, and "find seats together"
- **Test payments**: nothing is ever charged
- **Sign-in** with Google or email
- **QR tickets**, saved for offline use; cancel them or transfer them to a friend
- **Gate scanner** for staff that admits each ticket once

> **Demo project.** Team and stadium names are placeholders, and seats and prices are estimates.

---

## Download and use the app

You need an Android phone (Android 7 or later). The app looks for a booking server on your Wi-Fi, and uses the one online if there's none. The first connection can take about a minute, because the online server sleeps when nobody uses it. (Version 1.0 only looks on the Wi-Fi.)

### 1. Install the app on your phone

**[⬇ Download TicketBooker 1.1 (APK, 30 MB)](https://github.com/Raldhu/TicketBooker/releases/download/v1.1/TicketBooker-v1.1.apk)**

1. Open this page on your phone and tap the link above. Other versions are on the [releases page](https://github.com/Raldhu/TicketBooker/releases), under **Assets**.
2. Open the downloaded file. If Android asks, allow your browser to install unknown apps, then go back and tap **Install**.
3. If Play Protect warns about an unknown developer, that's because the app isn't on Google Play. Continue only if you downloaded it from this page.

If it says "App not installed", uninstall any older copy of TicketBooker and try again.

### 2. Start your own server (optional)

With a server on your computer, bookings are kept and friends on the same Wi-Fi see the same seats.

You need [Git](https://git-scm.com/downloads) and a [JDK](https://adoptium.net), version 17 or later. In a terminal (on Windows, use Git Bash):

```bash
git clone https://github.com/Raldhu/TicketBooker.git
cd TicketBooker
./scripts/start-server.sh
```

The first start downloads what it needs and can take a few minutes. It's ready when it prints `Server is up.` If the computer's firewall asks, allow access. To stop it later, run `./scripts/stop-server.sh`.

### 3. Book a seat

1. Open TicketBooker. It finds a server by itself. If it can't find your computer, type the address the computer printed, or see [Connecting phones](#connecting-phones).
2. Create an account with your email and tap the link sent to you, or continue with Google.
3. Pick an event, tap a stand, then tap **View seats**.
4. Tap a seat to see the view from it, then **Hold this seat**. You can hold up to 6 seats; a timer shows how long they're yours.
5. Open your basket and pay with a test card: `4242 4242 4242 4242`, any future expiry date and any 3-digit CVC. **Nothing is ever charged**, and real cards are refused.
6. Your ticket and its QR code are under **My tickets**, even when you're offline.

Friends on the same Wi-Fi can install the app too and book from the same seats. These are demo tickets: they don't admit you to a real event.

---

## For developers

**Stack:** Kotlin · Jetpack Compose · SceneView/Filament · React · TypeScript · Three.js · Ktor · SQLite · Firebase Authentication

```bash
./scripts/start-server.sh             # start the server in the background
./scripts/start-server.sh --install   # also build the app and install it on a USB-connected phone
./scripts/stop-server.sh              # stop it
./gradlew test                        # run all tests
```

| Folder | What's in it |
|---|---|
| `app/` | The Android app |
| `server/` | The booking server (Ktor and SQLite) |
| `shared/` | Code both use: booking rules, stadium layouts, 3D model generation |
| `web/` | The website: 3D stadium, live seats, sign-in, booking and tickets ([how to run it](web/README.md), [how to put it online](docs/DEPLOY.md)) |
| `e2e/` | Browser tests of the website ([how to run them](e2e/README.md)) |

To turn on sign-in, add your own Firebase project's `google-services.json` to `app/`. Without it, the server doesn't check who users are.

### Connecting phones

- **Same seats on every phone:** connect them all to the same computer; each keeps its own bookings. Tap **Change** on the event list to switch.
- **Phone can't find the server?** Allow port 8080 (TCP and UDP) in the computer's firewall, and turn off any VPN on the phone. Guest and office Wi-Fi often blocks it: use a home network or a phone hotspot.
- **Use Wi-Fi you trust:** traffic isn't encrypted.

### More documentation

- **[Project Guide](docs/PROJECT_GUIDE.md):** how everything works, every file explained, problems solved, scaling, and Q&A
- **[Reference](docs/REFERENCE.md):** release builds, test cards, server settings, adding stadiums, the API and the database

---

## License

The code is under the [MIT License](LICENSE), © 2026 Raldhu.

Exceptions:
- The venue files in `shared/src/main/resources/venues/` (`wembley.json`, `eden-gardens.json`, `wankhede.json`) are derived from OpenStreetMap, © OpenStreetMap contributors, under the [ODbL](https://opendatacommons.org/licenses/odbl/). Keep the attribution (the app shows it in the 3D view).
- Real club, competition and stadium names are placeholders for demonstration only and belong to their owners. The licence grants no rights to them.
