package com.hazzatur.dosis.desktop

import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermissions
import kotlin.concurrent.thread

/**
 * One Dosis per user. The first process holds an exclusive lock on `$data/dosis.lock` (taken BEFORE the database or
 * the settings are opened: two processes on one SQLite file / DataStore would corrupt it) and listens on a unix
 * socket in the runtime folder. A second process can't take the lock: it sends "show" (the first one raises its
 * window) and exits 0.
 */
class SingleInstance(private val lockFile: Path, private val socket: Path?) {
    private var channel: FileChannel? = null
    private var lock: FileLock? = null
    private var server: ServerSocketChannel? = null

    /** True when this process is now the only Dosis. Never throws: an unusable lock file counts as "not acquired". */
    fun tryAcquire(): Boolean = try {
        PrivateFiles.file(lockFile)
        val ch = FileChannel.open(lockFile, StandardOpenOption.WRITE)
        val l = ch.tryLock()
        if (l == null) {
            ch.close()
            false
        } else {
            channel = ch
            lock = l
            true
        }
    } catch (e: Exception) {
        // OverlappingFileLockException: this JVM already holds it (tests).
        Log.w("lock_failed", e::class)
        false
    }

    /** Listens for "show" from later launches; [onShow] runs on a background thread. */
    fun serve(onShow: () -> Unit) {
        val path = socket ?: return
        if (path.toString().toByteArray().size >= MAX_SOCKET_PATH) {
            Log.w("show_socket_path_too_long")
            return
        }
        try {
            // We hold the lock, so a socket file left here is stale (a crash).
            Files.deleteIfExists(path)
            val s = ServerSocketChannel.open(StandardProtocolFamily.UNIX)
            s.bind(UnixDomainSocketAddress.of(path))
            runCatching { Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rw-------")) }
            server = s
            thread(name = "dosis-show", isDaemon = true) {
                while (s.isOpen) {
                    try {
                        s.accept().use { c ->
                            val buf = ByteBuffer.allocate(16)
                            c.read(buf)
                            if (String(buf.array(), 0, buf.position()).trim() == "show") onShow()
                        }
                    } catch (e: Exception) {
                        if (s.isOpen) Log.w("show_socket_accept", e::class)
                    }
                }
            }
        } catch (e: Exception) {
            Log.w("show_socket_failed", e::class)
        }
    }

    /** From a second launch: asks the running Dosis to show its window. False when it can't be reached. */
    fun sendShow(): Boolean {
        val path = socket ?: return false
        return try {
            SocketChannel.open(UnixDomainSocketAddress.of(path)).use { it.write(ByteBuffer.wrap("show\n".toByteArray())) }
            true
        } catch (e: Exception) {
            Log.w("show_socket_unreachable", e::class)
            false
        }
    }

    fun release() {
        runCatching { server?.close() }
        socket?.let { runCatching { if (server != null) Files.deleteIfExists(it) } }
        runCatching { lock?.release() }
        runCatching { channel?.close() }
        server = null
        lock = null
        channel = null
    }

    companion object {
        /** sun_path is 108 bytes including the terminating NUL. */
        const val MAX_SOCKET_PATH = 108
    }
}
