package com.classityreal.iloadroid.core

import android.content.Context
import com.topjohnwu.superuser.Shell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Boots a hidden Alpine rootfs under the app's files dir and runs usbmuxd
 * as root so [DEFAULT_SOCKET] becomes reachable for ios-core.
 *
 * Always sets USBMUXD_SOCKET_ADDRESS so usbmuxd preflight and tools
 * (idevicepair / idevice_id) talk to our custom socket, not the default path.
 *
 * Layout:
 *   filesDir/container/rootfs   – Alpine minirootfs + usbmuxd packages
 *   /data/local/tmp/iloadroid-usbmuxd.sock – client socket (matches rust DEFAULT)
 */
object UsbmuxdService {

    const val DEFAULT_SOCKET = "/data/local/tmp/iloadroid-usbmuxd.sock"

    private const val ALPINE_URL =
        "https://dl-cdn.alpinelinux.org/alpine/v3.20/releases/aarch64/alpine-minirootfs-3.20.3-aarch64.tar.gz"

    data class Status(
        val running: Boolean,
        val socketExists: Boolean,
        val rootfsReady: Boolean,
        val message: String,
        val pairedDevices: List<String> = emptyList(),
    )

    private fun containerDir(context: Context): File =
        File(context.filesDir, "container").apply { mkdirs() }

    private fun rootfsDir(context: Context): File =
        File(containerDir(context), "rootfs").apply { mkdirs() }

    /** Env prefix so every tool + usbmuxd preflight sees our socket. */
    private fun socketEnv(): String =
        "USBMUXD_SOCKET_ADDRESS=$DEFAULT_SOCKET"

    fun status(context: Context): Status {
        val rootfsReady = File(rootfsDir(context), "bin/busybox").exists() ||
            File(rootfsDir(context), "bin/sh").exists()
        val socketExists = File(DEFAULT_SOCKET).exists()
        val running = socketExists && shellOk("test -S $DEFAULT_SOCKET") &&
            shellOk("pgrep -f usbmuxd >/dev/null 2>&1 || pidof usbmuxd >/dev/null 2>&1")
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

        try {
            if (!status(context).rootfsReady) {
                bootstrapRootfs(context, rootfs)
            }
            installPackages(rootfs)
            writeHelperScripts(rootfs)
            startDaemon(rootfs)
            Thread.sleep(1200)

            // Auto-pair so preflight / lockdown can complete after Trust dialog.
            val pairMsg = tryPair(rootfs)
            val devices = listDevices(rootfs)

            val base = status(context)
            when {
                base.running || base.socketExists -> {
                    val extra = buildString {
                        if (pairMsg.isNotBlank()) append(pairMsg)
                        if (devices.isNotEmpty()) {
                            if (isNotEmpty()) append(" · ")
                            append("devices: ${devices.joinToString()}")
                        }
                    }
                    base.copy(
                        message = listOf("usbmuxd running", extra)
                            .filter { it.isNotBlank() }
                            .joinToString(" — "),
                        pairedDevices = devices,
                    )
                }
                else -> {
                    val log = shell("tail -n 30 /data/local/tmp/iloadroid-usbmuxd.log 2>/dev/null || true")
                        .out.joinToString(" ").trim()
                    base.copy(
                        message = "Daemon started but socket not up. log: ${log.take(300).ifBlank { "empty" }}",
                    )
                }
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
        shell("pkill -f usbmuxd || killall usbmuxd || true")
        shell("rm -f $DEFAULT_SOCKET")
        status(context).copy(message = "usbmuxd stopped")
    }

    private fun bootstrapRootfs(context: Context, rootfs: File) {
        val cache = File(containerDir(context), "cache").apply { mkdirs() }
        val tarball = File(cache, "alpine-minirootfs.tar.gz")

        if (!tarball.exists() || tarball.length() < 1000) {
            download(ALPINE_URL, tarball)
        }
        shell("rm -rf ${rootfs.absolutePath}")
        shell("mkdir -p ${rootfs.absolutePath}")
        val extract = shell(
            "tar -xzf ${tarball.absolutePath} -C ${rootfs.absolutePath}",
        )
        if (extract.code != 0) {
            throw IllegalStateException(
                "Failed to extract Alpine rootfs: ${extract.err.joinToString(" ")}",
            )
        }
        writeResolv(rootfs)
        writeRepos(rootfs)
    }

    private fun writeResolv(rootfs: File) {
        shell("printf 'nameserver 8.8.8.8\\nnameserver 1.1.1.1\\n' > ${rootfs.absolutePath}/etc/resolv.conf")
    }

    private fun writeRepos(rootfs: File) {
        // usbmuxd is not in v3.20 community; it lives on edge.
        shell(
            "printf '%s\\n' " +
                "'https://dl-cdn.alpinelinux.org/alpine/edge/main' " +
                "'https://dl-cdn.alpinelinux.org/alpine/edge/community' " +
                "> ${rootfs.absolutePath}/etc/apk/repositories",
        )
    }

    private fun installPackages(rootfs: File) {
        val hasMux = File(rootfs, "usr/sbin/usbmuxd").exists() ||
            File(rootfs, "sbin/usbmuxd").exists()
        val hasPair = File(rootfs, "usr/bin/idevicepair").exists()
        if (hasMux && hasPair) return

        writeResolv(rootfs)
        writeRepos(rootfs)

        val r = chroot(
            rootfs,
            "apk update && apk add --no-cache ca-certificates usbmuxd libimobiledevice-progs",
        )
        val log = (r.out + r.err).joinToString(" ").trim()
        val okMux = File(rootfs, "usr/sbin/usbmuxd").exists() ||
            File(rootfs, "sbin/usbmuxd").exists()
        if (!okMux) {
            throw IllegalStateException(
                "apk add usbmuxd failed (code=${r.code}): ${log.take(500).ifBlank { "no apk output" }}",
            )
        }
    }

    /** Drop helper scripts so MT Manager / adb users get the env for free. */
    private fun writeHelperScripts(rootfs: File) {
        shell("mkdir -p ${rootfs.absolutePath}/etc/profile.d")
        shell(
            "printf '%s\\n' " +
                "'export USBMUXD_SOCKET_ADDRESS=$DEFAULT_SOCKET' " +
                "'export PATH=/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin' " +
                "> ${rootfs.absolutePath}/etc/profile.d/iloadroid.sh",
        )
        shell("chmod 644 ${rootfs.absolutePath}/etc/profile.d/iloadroid.sh 2>/dev/null || true")

        val container = rootfs.parentFile ?: return
        val helper = File(container, "enter-rootfs.sh")
        val script = buildString {
            appendLine("#!/system/bin/sh")
            appendLine("ROOTFS=\"${rootfs.absolutePath}\"")
            appendLine("export USBMUXD_SOCKET_ADDRESS=$DEFAULT_SOCKET")
            appendLine("export PATH=/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin")
            appendLine("exec chroot \"${'$'}ROOTFS\" /bin/sh -l \"${'$'}@\"")
        }
        helper.writeText(script)
        shell("chmod 755 ${helper.absolutePath}")
    }

    private fun startDaemon(rootfs: File) {
        shell("pkill -f usbmuxd || killall usbmuxd || true")
        shell("rm -f $DEFAULT_SOCKET")
        shell("mkdir -p /data/local/tmp")
        shell("mkdir -p ${rootfs.absolutePath}/var/lib/lockdown")
        shell("mkdir -p ${rootfs.absolutePath}/run")
        shell("mkdir -p ${rootfs.absolutePath}/data/local/tmp")

        shell("mountpoint -q ${rootfs.absolutePath}/dev || mount --bind /dev ${rootfs.absolutePath}/dev")
        shell("mkdir -p ${rootfs.absolutePath}/dev/bus/usb")
        shell("mountpoint -q ${rootfs.absolutePath}/dev/bus/usb || mount --bind /dev/bus/usb ${rootfs.absolutePath}/dev/bus/usb 2>/dev/null || true")
        shell("mountpoint -q ${rootfs.absolutePath}/proc || mount -t proc proc ${rootfs.absolutePath}/proc")
        shell("mountpoint -q ${rootfs.absolutePath}/sys || mount -t sysfs sys ${rootfs.absolutePath}/sys")
        shell("mountpoint -q ${rootfs.absolutePath}/data/local/tmp || mount --bind /data/local/tmp ${rootfs.absolutePath}/data/local/tmp")

        // Critical: USBMUXD_SOCKET_ADDRESS so preflight (libimobiledevice inside usbmuxd) finds our socket.
        val env = socketEnv()
        shell(
            "$env PATH=/usr/sbin:/usr/bin:/sbin:/bin " +
                "chroot ${rootfs.absolutePath} " +
                "/usr/sbin/usbmuxd -f --socket $DEFAULT_SOCKET --pidfile NONE -v " +
                ">/data/local/tmp/iloadroid-usbmuxd.log 2>&1 &",
        )
        // Fallback path if binary is under /sbin only
        if (!shellOk("pgrep -f usbmuxd >/dev/null 2>&1 || pidof usbmuxd >/dev/null 2>&1")) {
            shell(
                "$env PATH=/usr/sbin:/usr/bin:/sbin:/bin " +
                    "chroot ${rootfs.absolutePath} " +
                    "/sbin/usbmuxd -f --socket $DEFAULT_SOCKET --pidfile NONE -v " +
                    ">/data/local/tmp/iloadroid-usbmuxd.log 2>&1 &",
            )
        }
    }

    private fun tryPair(rootfs: File): String {
        if (!File(rootfs, "usr/bin/idevicepair").exists()) {
            return "idevicepair not installed"
        }
        val r = chroot(rootfs, "idevicepair pair")
        val log = (r.out + r.err).joinToString(" ").trim()
        return when {
            log.contains("SUCCESS", ignoreCase = true) -> "paired"
            log.contains("Already paired", ignoreCase = true) -> "already paired"
            log.contains("No device", ignoreCase = true) -> "no device to pair (unlock + plug in)"
            log.isBlank() -> "pair: exit ${r.code}"
            else -> "pair: ${log.take(160)}"
        }
    }

    private fun listDevices(rootfs: File): List<String> {
        if (!File(rootfs, "usr/bin/idevice_id").exists()) return emptyList()
        val r = chroot(rootfs, "idevice_id -l")
        return (r.out + r.err)
            .map { it.trim() }
            .filter { it.matches(Regex("[0-9A-Fa-f-]{20,}")) }
            .distinct()
    }

    private fun chroot(rootfs: File, innerCmd: String): Shell.Result {
        shell("mountpoint -q ${rootfs.absolutePath}/dev || mount --bind /dev ${rootfs.absolutePath}/dev")
        shell("mountpoint -q ${rootfs.absolutePath}/proc || mount -t proc proc ${rootfs.absolutePath}/proc")
        val quoted = shellQuote(innerCmd)
        // Always inject socket env for tools talking to usbmuxd.
        return shell(
            "${socketEnv()} PATH=/usr/sbin:/usr/bin:/sbin:/bin " +
                "chroot ${rootfs.absolutePath} /bin/sh -c $quoted",
        )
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
