# Putting TicketBooker online

One Docker image runs everything: the server, and the website it serves. This page uses [Render](https://render.com), whose free plan costs nothing and includes HTTPS. The image isn't tied to it: any host that runs a container works.

## Before you start

Set up the website's sign-in as described in [web/README.md](../web/README.md#with-sign-in-like-the-android-app). You need two values from there: the **project ID** and the web app's **API key**. Neither is a secret (every visitor's browser gets them), but they're not in the repository, so that a copy of it doesn't use your Firebase project.

## Steps

1. Push the repository to GitHub, with `render.yaml` on `main`.
2. On Render: **New → Blueprint**, and choose the repository.
3. Fill in `FIREBASE_PROJECT_ID` and `FIREBASE_WEB_API_KEY`, then apply. The first build takes several minutes.
4. Copy the address Render gives the service, such as `ticketbooker-ab12.onrender.com`.
5. In the Firebase console, **Authentication → Settings → Authorized domains → Add domain**, and paste it without `https://`. Until then, "Continue with Google" fails there.
6. Open the address, sign in, and book a seat.

From then on, every push to `main` that passes the checks goes online by itself.

**The gate scanner:** add an environment variable `STAFF_EMAILS` in Render with the accounts that may scan, separated by commas.

**The Android app** (1.1 and later) uses the server at `onlineServer` in `app/build.gradle.kts` when there's none on the Wi-Fi. Put your own address there, or type it, with `https://`, where the app asks for the server.

## What the free plan can't do

- **It sleeps** after 15 minutes without visitors. The next one waits about a minute.
- **It forgets.** Bookings are files on its disk, which the free plan clears whenever it sleeps, restarts or updates. Accounts are kept, because they're Firebase's. That's fine for a demo.

To keep bookings, change `render.yaml` to a paid plan and add a disk; the database and the key that signs tickets are both in `/data`:

```yaml
    plan: starter
    disk:
      name: data
      mountPath: /data
      sizeGB: 1
```

Run only one instance: the server keeps live seats in memory.

## On your own computer

```bash
docker build --build-arg FIREBASE_PROJECT_ID=your-project --build-arg FIREBASE_WEB_API_KEY=your-key -t ticketbooker .
docker run -p 8080:8080 -e FIREBASE_PROJECT_ID=your-project -v ticketbooker:/data ticketbooker
```

Then open http://localhost:8080. The image doesn't start without a Firebase project, because then anyone could say they're anyone.
