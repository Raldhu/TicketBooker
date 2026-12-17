package com.ticket.booker3d.server.db

import com.ticket.booker3d.api.Wire
import com.ticket.booker3d.data.BookingStore
import com.ticket.booker3d.data.Hold
import com.ticket.booker3d.data.StoredState
import com.ticket.booker3d.data.Ticket
import com.ticket.booker3d.payments.PaymentIntent
import com.ticket.booker3d.server.auth.AuthUser
import com.ticket.booker3d.server.auth.UserDirectory
import java.io.File
import java.sql.Connection
import java.sql.DriverManager

/**
 * [BookingStore] in a single SQLite file. One connection, used under a lock: the engine already
 * serialises its writes, and SQLite allows one writer at a time anyway.
 *
 * The primary key on booked_seats (event_id, seat_id) is the last line of defence against
 * double booking: even a bug in the engine can't sell the same seat twice.
 */
class SqliteBookingStore(path: String) : BookingStore, UserDirectory, AutoCloseable {

    private val db: Connection

    init {
        File(path).absoluteFile.parentFile?.mkdirs()
        db = DriverManager.getConnection("jdbc:sqlite:$path")
        db.createStatement().use { st ->
            st.execute("PRAGMA journal_mode = WAL") // crash-safe, readers don't block the writer
            st.execute("PRAGMA synchronous = NORMAL")
            st.execute("PRAGMA foreign_keys = ON")
            st.execute("PRAGMA busy_timeout = 5000")
        }
        migrate()
    }

    // ---------- schema ----------

    /** Upgrades the schema step by step; PRAGMA user_version records how far a file has got. */
    private fun migrate() {
        val version = db.createStatement().use { it.executeQuery("PRAGMA user_version").use { rs -> rs.getInt(1) } }
        val steps = listOf(
            """
            CREATE TABLE counters (
                name  TEXT PRIMARY KEY,
                value INTEGER NOT NULL
            );
            CREATE TABLE bookings (
                ref        TEXT PRIMARY KEY,
                user_id    TEXT NOT NULL,
                event_id   TEXT NOT NULL,
                total      INTEGER NOT NULL,
                booked_at  INTEGER NOT NULL,
                ticket     TEXT NOT NULL            -- the Ticket as JSON, exactly as sold
            );
            CREATE INDEX bookings_by_user ON bookings(user_id, booked_at);
            CREATE TABLE booked_seats (
                event_id TEXT NOT NULL,
                seat_id  TEXT NOT NULL,
                ref      TEXT NOT NULL REFERENCES bookings(ref) ON DELETE CASCADE,
                user_id  TEXT NOT NULL,
                PRIMARY KEY (event_id, seat_id)     -- a seat can only be sold once
            );
            CREATE TABLE holds (
                id         TEXT PRIMARY KEY,
                event_id   TEXT NOT NULL,
                user_id    TEXT NOT NULL,
                expires_at INTEGER NOT NULL
            );
            CREATE TABLE held_seats (
                hold_id  TEXT NOT NULL REFERENCES holds(id) ON DELETE CASCADE,
                event_id TEXT NOT NULL,
                seat_id  TEXT NOT NULL,
                position INTEGER NOT NULL,          -- keeps the basket in the order seats were added
                PRIMARY KEY (event_id, seat_id)
            );
            """,
            // 2: card payments (sandbox). One row per checkout, updated as attempts happen.
            """
            CREATE TABLE payments (
                id          TEXT PRIMARY KEY,
                hold_id     TEXT NOT NULL,
                user_id     TEXT NOT NULL,
                event_id    TEXT NOT NULL,
                amount      INTEGER NOT NULL,
                currency    TEXT NOT NULL,
                status      TEXT NOT NULL,
                booking_ref TEXT,
                created_at  INTEGER NOT NULL,
                payment     TEXT NOT NULL           -- the PaymentIntent as JSON
            );
            CREATE INDEX payments_by_user ON payments(user_id, created_at);
            """,
            // 3: signed-in users (Firebase), so tickets can be sent to an email address.
            """
            CREATE TABLE users (
                uid        TEXT PRIMARY KEY,
                email      TEXT,                    -- only if Google verified it
                name       TEXT,
                first_seen INTEGER NOT NULL,
                last_seen  INTEGER NOT NULL
            );
            CREATE UNIQUE INDEX users_by_email ON users(email);
            """,
        )
        for ((i, sql) in steps.withIndex()) {
            if (i < version) continue
            transaction {
                db.createStatement().use { st -> sql.split(";").map(String::trim).filter(String::isNotEmpty).forEach(st::execute) }
                db.createStatement().use { it.execute("PRAGMA user_version = ${i + 1}") }
            }
        }
    }

    // ---------- BookingStore ----------

    @Synchronized
    override fun load(): StoredState {
        val booked = HashMap<String, HashMap<String, String>>()
        query("SELECT event_id, seat_id, user_id FROM booked_seats") { rs ->
            while (rs.next()) booked.getOrPut(rs.getString(1)) { HashMap() }[rs.getString(2)] = rs.getString(3)
        }
        val seatsByHold = HashMap<String, MutableList<String>>()
        query("SELECT hold_id, seat_id FROM held_seats ORDER BY hold_id, position") { rs ->
            while (rs.next()) seatsByHold.getOrPut(rs.getString(1)) { ArrayList() } += rs.getString(2)
        }
        val holds = ArrayList<Hold>()
        query("SELECT id, event_id, user_id, expires_at FROM holds") { rs ->
            while (rs.next()) {
                val id = rs.getString(1)
                holds += Hold(id, rs.getString(2), seatsByHold[id].orEmpty(), rs.getString(3), rs.getLong(4))
            }
        }
        val tickets = ArrayList<Pair<String, Ticket>>()
        query("SELECT user_id, ticket FROM bookings ORDER BY booked_at") { rs ->
            while (rs.next()) tickets += rs.getString(1) to Wire.json.decodeFromString<Ticket>(rs.getString(2))
        }
        val payments = ArrayList<PaymentIntent>()
        query("SELECT payment FROM payments") { rs ->
            while (rs.next()) payments += Wire.json.decodeFromString<PaymentIntent>(rs.getString(1))
        }
        val nextId = query("SELECT value FROM counters WHERE name = 'next_id'") { rs -> if (rs.next()) rs.getLong(1) else 1L }
        return StoredState(booked, holds, tickets, payments, nextId)
    }

    @Synchronized
    override fun saveHold(hold: Hold) = transaction {
        update("INSERT OR REPLACE INTO holds (id, event_id, user_id, expires_at) VALUES (?, ?, ?, ?)",
            hold.id, hold.eventId, hold.userId, hold.expiresAtMillis)
        update("DELETE FROM held_seats WHERE hold_id = ?", hold.id)
        hold.seatIds.forEachIndexed { i, seat ->
            update("INSERT INTO held_seats (hold_id, event_id, seat_id, position) VALUES (?, ?, ?, ?)", hold.id, hold.eventId, seat, i)
        }
    }

    @Synchronized
    override fun deleteHold(holdId: String) {
        update("DELETE FROM holds WHERE id = ?", holdId) // held_seats go with it (ON DELETE CASCADE)
    }

    @Synchronized
    override fun book(ticket: Ticket, userId: String, fromHoldId: String, payment: PaymentIntent) = transaction {
        writePayment(payment)
        update("DELETE FROM holds WHERE id = ?", fromHoldId)
        update(
            "INSERT INTO bookings (ref, user_id, event_id, total, booked_at, ticket) VALUES (?, ?, ?, ?, ?, ?)",
            ticket.bookingRef, userId, ticket.eventId, ticket.totalPrice, ticket.bookedAtMillis,
            ticketJson(ticket),
        )
        ticket.seats.forEach { seat ->
            update("INSERT INTO booked_seats (event_id, seat_id, ref, user_id) VALUES (?, ?, ?, ?)",
                ticket.eventId, seat.seatId, ticket.bookingRef, userId)
        }
    }

    @Synchronized
    override fun savePayment(payment: PaymentIntent) = writePayment(payment)

    private fun writePayment(p: PaymentIntent) = update(
        """INSERT OR REPLACE INTO payments (id, hold_id, user_id, event_id, amount, currency, status, booking_ref, created_at, payment)
           VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
        p.id, p.holdId, p.userId, p.eventId, p.amount, p.currency, p.status.name, p.bookingRef,
        p.createdAtMillis, Wire.json.encodeToString(PaymentIntent.serializer(), p),
    )

    @Synchronized
    override fun saveNextId(nextId: Long) {
        update("INSERT INTO counters (name, value) VALUES ('next_id', ?) ON CONFLICT(name) DO UPDATE SET value = excluded.value", nextId)
    }

    @Synchronized
    override fun updateTicket(ticket: Ticket, userId: String) = transaction {
        update("UPDATE bookings SET user_id = ?, ticket = ? WHERE ref = ?", userId, ticketJson(ticket), ticket.bookingRef)
        update("UPDATE booked_seats SET user_id = ? WHERE ref = ?", userId, ticket.bookingRef)
    }

    @Synchronized
    override fun cancel(ticket: Ticket, payment: PaymentIntent?) = transaction {
        // The booking row stays (with its cancelled ticket) as the record; the seats go back on sale.
        update("UPDATE bookings SET ticket = ? WHERE ref = ?", ticketJson(ticket), ticket.bookingRef)
        update("DELETE FROM booked_seats WHERE ref = ?", ticket.bookingRef)
        if (payment != null) writePayment(payment)
    }

    // ---------- UserDirectory ----------

    private val seen = java.util.concurrent.ConcurrentHashMap<String, AuthUser>()

    @Synchronized
    override fun remember(user: AuthUser) {
        if (seen[user.uid] == user) return // already recorded this run, unchanged
        val now = System.currentTimeMillis()
        transaction {
            // An email moves to whichever account verified it last.
            if (user.email != null) update("UPDATE users SET email = NULL WHERE email = ? AND uid <> ?", user.email, user.uid)
            update(
                """INSERT INTO users (uid, email, name, first_seen, last_seen) VALUES (?, ?, ?, ?, ?)
                   ON CONFLICT(uid) DO UPDATE SET email = excluded.email, name = excluded.name, last_seen = excluded.last_seen""",
                user.uid, user.email, user.name, now, now,
            )
        }
        seen[user.uid] = user
    }

    @Synchronized
    override fun uidForEmail(email: String): String? {
        db.prepareStatement("SELECT uid FROM users WHERE email = ?").use { st ->
            st.setString(1, email.trim().lowercase())
            st.executeQuery().use { rs -> return if (rs.next()) rs.getString(1) else null }
        }
    }

    /** Stored without its code: codes are signed fresh on every response. */
    private fun ticketJson(t: Ticket) = Wire.json.encodeToString(Ticket.serializer(), t.copy(qr = null))

    @Synchronized
    override fun close() = db.close()

    // ---------- helpers ----------

    private fun <T> transaction(block: () -> T): T {
        db.autoCommit = false
        try {
            val result = block()
            db.commit()
            return result
        } catch (e: Throwable) {
            db.rollback()
            throw e
        } finally {
            db.autoCommit = true
        }
    }

    private fun update(sql: String, vararg args: Any?) {
        db.prepareStatement(sql).use { st ->
            args.forEachIndexed { i, a -> st.setObject(i + 1, a) }
            st.executeUpdate()
        }
    }

    private fun <T> query(sql: String, read: (java.sql.ResultSet) -> T): T =
        db.createStatement().use { st -> st.executeQuery(sql).use(read) }
}
