package com.classityreal.iloadroid.core

import android.content.Context
import com.topjohnwu.superuser.Shell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Boots a hidden Alpine (proot) rootfs under the app's files dir and runs
 * usbmuxd as root so [DEFAULT_SOCKET] becomes reachable for ios-core.
 *
 * Layout:
 *   filesDir/container/rootfs   – Alpine minirootfs
 *   filesDir/container/proot    – proot binary
 *   /data/local/tmp/iloadroid-usbmuxd.sock – client socket (matches rust DEFAULT)
 */
object UsbmuxdService {

    const val DEFAULT_SOCKET = "/data/local/tmp/iloadroid-usbmuxd.sock"

    private const val ALPINE_URL =
        "https://dl-cdn.alpinelinux.org/alpine/v3.20/releases/aarch64/alpine-minirootfs-3.20.3-aarch64.tar.gz"
    private const val PROOT_URL =
        "https://github.com/proot-me/proot/releases/download/v5.3.0/proot-v5.3.0-aarch64-static"

    data class Status(
        val running: Boolean,
        val socketExists: Boolean,
        val rootfsReady: Boolean,
        val message: String,
    )

    private fun containerDir(context: Context): File =
        File(context.filesDir, "container").apply { mkdirs() }

    private fun rootfsDir(context: Context): File =
        File(containerDir(context), "rootfs").apply { mkdirs() }

    private fun prootFile(context: Context): File =
        File(containerDir(context), "proot")

    fun status(context: Context): Status {
        val rootfsReady = File(rootfsDir(context), "bin/busybox").exists() ||
            File(rootfsDir(context), "bin/sh").exists()
        val socketExists = File(DEFAULT_SOCKET).exists()
        val running = socketExists && shellOk("test -S $DEFAULT_SOCKET")
        return Status(
            running = running,
            socketExists = socketExists,
            rootfsReady = rootfsReady,
            message = when {
                running -> "usbmuxd running"
                rootfsReady -> "Container ready — start usbmuxd"
                else -> "Container not installed yet"
            },
        )
    }

    suspend fun ensureRunning(context: Context): Status = withContext(Dispatchers.IO) {
        if (!Shell.getShell().isRoot) {
            return@withContext Status(
                running = false,
                socketExists = false,
                rootfsReady = false,
                message = "Root required to start usbmuxd container",
            )
        }

        val rootfs = rootfsDir(context)
        val proot = prootFile(context)

        try {
            if (!status(context).rootfsReady) {
                bootstrapRootfs(context, rootfs, proot)
            }
            installPackages(context, rootfs, proot)
            startDaemon(context, rootfs, proot)
            Thread.sleep(800)
            status(context).let {
                if (it.running) it
                else it.copy(message = "Started container but socket not up yet — plug in device / retry")
            }
        } catch (e: Exception) {
            Status(
                running = false,
                socketExists = File(DEFAULT_SOCKET).exists(),
                rootfsReady = status(context).rootfsReady,
                message = e.message ?: "Failed to start usbmuxd",
            )
        }
    }

    suspend fun stop(context: Context): Status = withContext(Dispatchers.IO) {
        shell("pkill -f usbmuxd || true")
        shell("rm -f $DEFAULT_SOCKET")
        status(context).copy(message = "usbmuxd stopped")
    }

    private fun bootstrapRootfs(context: Context, rootfs: File, proot: File) {
        val cache = File(containerDir(context), "cache").apply { mkdirs() }
        val tarball = File(cache, "alpine-minirootfs.tar.gz")

        if (!proot.exists() || proot.length() < 1000) {
            download(PROOT_URL, proot)
            shell("chmod 755 ${proot.absolutePath}")
        }
        if (!tarball.exists() || tarball.length() < 1000) {
            download(ALPINE_URL, tarball)
        }
        shell("rm -rf ${rootfs.absolutePath}/*")
        val extract = shell(
            "tar -xzf ${tarball.absolutePath} -C ${rootfs.absolutePath}",
        )
        if (extract.code != 0) {
            throw IllegalStateException(
                "Failed to extract Alpine rootfs: ${extract.err.joinToString(" ")}",
            )
        }
        shell(
            "echo 'nameserver 8.8.8.8' > ${rootfs.absolutePath}/etc/resolv.conf",
        )
    }

    private fun installPackages(context: Context, rootfs: File, proot: File) {
        if (File(rootfs, "usr/sbin/usbmuxd").exists() || File(rootfs, "sbin/usbmuxd").exists()) {
            return
        }
        // minirootfs only ships the "main" repo; usbmuxd lives in "community".
        shell(
            "printf '%s\n' " +
                "'https://dl-cdn.alpinelinux.org/alpine/v3.20/main' " +
                "'https://dl-cdn.alpinelinux.org/alpine/v3.20/community' " +
                "> ${rootfs.absolutePath}/etc/apk/repositories",
        )
        shell("echo 'nameserver 8.8.8.8' > ${rootfs.absolutePath}/etc/resolv.conf")
        shell("echo 'nameserver 1.1.1.1' >> ${rootfs.absolutePath}/etc/resolv.conf")

        val r = prootExec(
            context, rootfs, proot,
            "sh -c '" +
                "apk update 2>&1 && " +
                "apk add --no-cache usbmuxd libusb 2>&1" +
                "'",
        )
        val log = (r.out + r.err).joinToString(" ").trim()
        val hasBinary = File(rootfs, "usr/sbin/usbmuxd").exists() ||
            File(rootfs, "sbin/usbmuxd").exists()
        if (!hasBinary) {
            throw IllegalStateException(
                "apk add usbmuxd failed (code=${r.code}): ${log.take(400).ifBlank { "no apk output" }}",
            )
        }
    }

    private fun startDaemon(context: Context, rootfs: File, proot: File) {
        shell("pkill -f usbmuxd || true")
        shell("rm -f $DEFAULT_SOCKET")
        shell("mkdir -p /data/local/tmp")
        shell("mkdir -p ${rootfs.absolutePath}/var/lib/lockdown")
        shell("mkdir -p ${rootfs.absolutePath}/run")

        val cmd = buildString {
            append(proot.absolutePath)
            append(" -0 -r ${rootfs.absolutePath}")
            append(" -b /dev:/dev")
            append(" -b /dev/bus/usb:/dev/bus/usb")
            append(" -b /proc:/proc")
            append(" -b /sys:/sys")
            append(" -b /data/local/tmp:/data/local/tmp")
            append(" -w /")
            append(" /usr/sbin/usbmuxd -f --socket $DEFAULT_SOCKET --pidfile NONE -v")
            append(" || /sbin/usbmuxd -f --socket $DEFAULT_SOCKET --pidfile NONE -v")
        }
        val launched = shell("nohup $cmd >/data/local/tmp/iloadroid-usbmuxd.log 2>&1 &")
        if (launched.code != 0) {
            throw IllegalStateException(
                "Failed to launch usbmuxd: ${launched.err.joinToString(" ")}",
            )
        }
    }

    private fun prootExec(
        context: Context,
        rootfs: File,
        proot: File,
        innerCmd: String,
    ): Shell.Result {
        val cmd = buildString {
            append(proot.absolutePath)
            append(" -0 -r ${rootfs.absolutePath}")
            append(" -b /dev:/dev")
            append(" -b /proc:/proc")
            append(" -b /sys:/sys")
            append(" -b /dev/urandom:/dev/urandom")
            append(" -w /")
            append(" /bin/sh -c ")
            append(shellQuote(innerCmd))
        }
        return shell(cmd)
    }

    private fun download(url: String, dest: File) {
        dest.parentFile?.mkdirs()
        val tmp = File(dest.absolutePath + ".part")
        val r = shell(
            "curl -L --fail --retry 3 -o ${tmp.absolutePath} ${shellQuote(url)} " +
                "|| wget -O ${tmp.absolutePath} ${shellQuote(url)}",
        )
        if (r.code != 0 || !tmp.exists() || tmp.length() < 100) {
            try {
                java.net.URL(url).openStream().use { input ->
                    tmp.outputStream().use { output -> input.copyTo(output) }
                }
            } catch (e: Exception) {
                throw IllegalStateException(
                    "Download failed ($url): ${r.err.joinToString(" ").ifBlank { e.message }}",
                )
            }
        }
        if (!tmp.renameTo(dest)) {
            tmp.copyTo(dest, overwrite = true)
            tmp.delete()
        }
    }

    private fun shell(cmd: String): Shell.Result =
        Shell.cmd(cmd).exec()

    private fun shellOk(cmd: String): Boolean =
        Shell.cmd(cmd).exec().isSuccess

    private fun shellQuote(s: String): String =
        "'" + s.replace("'", "'\\''") + "'"
}
