package com.labos.labconnect.agent.analyzers

import com.google.crypto.tink.Aead
import com.labos.labconnect.common.OwnerOnly
import org.slf4j.LoggerFactory
import org.sqlite.SQLiteErrorCode
import org.sqlite.SQLiteException
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.security.GeneralSecurityException
import java.sql.Connection
import java.sql.DriverManager
import java.sql.PreparedStatement
import java.sql.SQLException
import java.time.Clock
import java.util.UUID

/** Where the buffer and its key are kept. */
internal data class BufferFiles(
    val database: Path,
    val key: Path,
) {
    constructor(directory: Path) : this(directory.resolve("buffer.db"), directory.resolve("buffer.key"))
}

/** A message in the buffer, opened. */
internal data class Buffered(
    val id: UUID,
    val content: ByteArray,
) {
    override fun equals(other: Any?): Boolean = other is Buffered && id == other.id && content.contentEquals(other.content)

    override fun hashCode(): Int = id.hashCode()
}

/** A message the cloud refused, or that couldn't be read, and why; [content] is null when it can't be opened. */
internal data class Refused(
    val id: UUID,
    val reason: String,
    val content: ByteArray?,
) {
    override fun equals(other: Any?): Boolean = other is Refused && id == other.id && reason == other.reason

    override fun hashCode(): Int = id.hashCode()
}

/**
 * What the agent holds of the lab's patients while the cloud is away (guide §11.4, ADR-122): a
 * SQLite file of the analyzer messages still to go and the order cache, each sealed with a key of
 * this PC's ([BufferKey]). A message is on the disk before [add] returns, whatever happens to the
 * PC next, and every failure to write is an [IOException], so an analyzer isn't told a message is
 * safe when it isn't.
 */
internal class OfflineBuffer private constructor(
    private val connection: Connection,
    private val aead: Aead,
) : AutoCloseable {
    /** Keeps message [id] after those already there. */
    fun add(
        id: UUID,
        content: ByteArray,
    ): Unit =
        run("insert into message (id, state, sealed) values (?, '$PENDING', ?)") {
            setString(1, id.toString())
            setBytes(2, aead.encrypt(content, contextOf(id)))
        }

    /** The messages still to go, in the order they came. One that can't be opened is refused, not lost. */
    @Synchronized
    fun pending(): List<Buffered> =
        rows(PENDING).mapNotNull { (id, sealed, _) ->
            opened(id, sealed)?.let { Buffered(id, it) } ?: null.also { refuse(id, "It couldn't be opened with this PC's key") }
        }

    /** The messages set aside, for support to look at. */
    @Synchronized
    fun refused(): List<Refused> = rows(REFUSED).map { (id, sealed, reason) -> Refused(id, reason.orEmpty(), opened(id, sealed)) }

    /** Message [id] is done with: it is deleted. */
    fun remove(id: UUID): Unit = run("delete from message where id = ?") { setString(1, id.toString()) }

    /** Sets message [id] aside with the [reason]; it is never deleted. */
    fun refuse(
        id: UUID,
        reason: String,
    ): Unit =
        run("update message set state = '$REFUSED', reason = ? where id = ?") {
            setString(1, reason)
            setString(2, id.toString())
        }

    /** What is kept under [name]; null when nothing is, or it can't be opened. */
    @Synchronized
    fun value(name: String): ByteArray? =
        guarded {
            connection.prepareStatement("select sealed from value where name = ?").use { statement ->
                statement.setString(1, name)
                statement.executeQuery().use { if (it.next()) it.getBytes(1) else null }
            }
        }?.let { sealed ->
            try {
                aead.decrypt(sealed, name.toByteArray())
            } catch (_: GeneralSecurityException) {
                null
            }
        }

    /** Keeps [content] under [name], in place of what was there; null keeps nothing. */
    fun keep(
        name: String,
        content: ByteArray?,
    ) {
        if (content == null) {
            run("delete from value where name = ?") { setString(1, name) }
        } else {
            run("insert into value (name, sealed) values (?, ?) on conflict (name) do update set sealed = excluded.sealed") {
                setString(1, name)
                setBytes(2, aead.encrypt(content, name.toByteArray()))
            }
        }
    }

    @Synchronized
    override fun close() = connection.close()

    private fun rows(state: String): List<Triple<UUID, ByteArray, String?>> =
        guarded {
            connection.prepareStatement("select id, sealed, reason from message where state = ? order by seq").use { statement ->
                statement.setString(1, state)
                statement.executeQuery().use { rows ->
                    buildList {
                        while (rows.next()) {
                            add(Triple(UUID.fromString(rows.getString("id")), rows.getBytes("sealed"), rows.getString("reason")))
                        }
                    }
                }
            }
        }

    private fun opened(
        id: UUID,
        sealed: ByteArray,
    ): ByteArray? =
        try {
            aead.decrypt(sealed, contextOf(id))
        } catch (_: GeneralSecurityException) {
            null
        }

    @Synchronized
    private fun run(
        sql: String,
        fill: PreparedStatement.() -> Unit,
    ) {
        guarded {
            connection.prepareStatement(sql).use {
                it.fill()
                it.executeUpdate()
            }
        }
    }

    private fun prepare() {
        guarded { connection.createStatement().use { statement -> SETUP.forEach(statement::execute) } }
        val check = guarded { connection.createStatement().use { it.executeQuery("select 1 from value where name = '$CHECK'").next() } }
        if (!check) {
            keep(CHECK, CHECK.toByteArray())
        } else if (value(CHECK) == null) {
            throw GeneralSecurityException("The buffer was sealed with another key")
        }
    }

    companion object {
        private const val PENDING = "pending"
        private const val REFUSED = "refused"

        /** A value every buffer keeps, to tell at once whether the key is its own. */
        private const val CHECK = "key-check"
        private const val BUSY_MILLIS = 5_000
        private val log = LoggerFactory.getLogger(OfflineBuffer::class.java)

        /** A write is on the disk before it returns, and what is deleted is overwritten. */
        private val SETUP =
            listOf(
                "pragma busy_timeout = $BUSY_MILLIS",
                "pragma journal_mode = wal",
                "pragma synchronous = full",
                "pragma secure_delete = on",
                """
                create table if not exists message (
                  seq    integer primary key autoincrement,
                  id     text not null unique,
                  state  text not null check (state in ('$PENDING', '$REFUSED')),
                  sealed blob not null,
                  reason text
                ) strict
                """.trimIndent(),
                "create table if not exists value (name text primary key, sealed blob not null) strict",
            )

        /**
         * The buffer in [files], made if need be. One this PC can't open, because its key is gone or
         * another PC's, or the file is damaged, is moved aside whole, never deleted, and a new one
         * starts: the analyzers go on being heard.
         */
        fun open(
            files: BufferFiles,
            protection: KeyProtection,
            clock: Clock,
        ): OfflineBuffer {
            OwnerOnly.directory(files.database.toAbsolutePath().parent)
            return try {
                opened(files, protection)
            } catch (problem: GeneralSecurityException) {
                startAgain(files, protection, clock, problem)
            } catch (problem: DamagedBuffer) {
                startAgain(files, protection, clock, problem)
            }
        }

        /**
         * The buffer already in [files], which stays where it is if it can't be opened: for looking
         * at it from another program, perhaps while the agent runs.
         *
         * @throws GeneralSecurityException if this account can't open its key.
         */
        fun existing(
            files: BufferFiles,
            protection: KeyProtection,
        ): OfflineBuffer = opened(files, protection)

        private fun startAgain(
            files: BufferFiles,
            protection: KeyProtection,
            clock: Clock,
            problem: Exception,
        ): OfflineBuffer {
            val aside = OwnerOnly.directory(files.database.resolveSibling("buffer-unreadable-${clock.instant().toEpochMilli()}"))
            listOf("", "-wal", "-shm")
                .map { files.database.resolveSibling("${files.database.fileName}$it") }
                .plusElement(files.key)
                .filter(Files::exists)
                .forEach { Files.move(it, aside.resolve(it.fileName)) }
            log.error("The buffer couldn't be opened ({}); it is kept in {} and a new one started", problem.message, aside)
            return opened(files, protection)
        }

        private fun opened(
            files: BufferFiles,
            protection: KeyProtection,
        ): OfflineBuffer {
            if (Files.exists(files.database) && !Files.exists(files.key)) throw GeneralSecurityException("The buffer's key is gone")
            val aead = BufferKey.open(files.key, protection)
            OwnerOnly.create(files.database)
            val connection = guarded { DriverManager.getConnection("jdbc:sqlite:${files.database.toAbsolutePath()}") }
            val buffer = OfflineBuffer(connection, aead)
            var ready = false
            try {
                buffer.prepare()
                ready = true
            } finally {
                if (!ready) connection.close()
            }
            return buffer
        }

        private fun contextOf(id: UUID): ByteArray = "message/$id".toByteArray()

        /** What [work] gives, with the database's own failures as [IOException]s. */
        private inline fun <T> guarded(work: () -> T): T =
            try {
                work()
            } catch (problem: SQLiteException) {
                when (problem.resultCode) {
                    SQLiteErrorCode.SQLITE_NOTADB, SQLiteErrorCode.SQLITE_CORRUPT -> throw DamagedBuffer(problem)
                    else -> throw IOException("The buffer couldn't be used: ${problem.message}", problem)
                }
            } catch (problem: SQLException) {
                throw IOException("The buffer couldn't be used: ${problem.message}", problem)
            }
    }

    /** The buffer's file isn't one SQLite can read. */
    private class DamagedBuffer(
        cause: SQLException,
    ) : IOException("The buffer is damaged: ${cause.message}", cause)
}
