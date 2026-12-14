package com.andrei1058.bedwars.commands.bedwars.subcmds.sensitive

import com.andrei1058.bedwars.BedWars
import com.andrei1058.bedwars.api.command.ParentCommand
import com.andrei1058.bedwars.api.command.SubCommand
import com.andrei1058.bedwars.arena.Arena
import com.andrei1058.bedwars.arena.Misc
import com.andrei1058.bedwars.arena.SetupSession
import com.andrei1058.bedwars.configuration.Permissions
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.jar.JarFile
import net.md_5.bungee.api.chat.ClickEvent
import org.bukkit.Bukkit
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player

/**
 * `/bw update` checks GitHub Releases for a newer version; `/bw update confirm` downloads the release jar into
 * Bukkit's `update/` folder so it is applied on the next server restart.
 */
open class Update(parent: ParentCommand, name: String) : SubCommand(parent, name) {

    override fun execute(args: Array<String>, s: CommandSender): Boolean {
        if (args.size > 1 || (args.size == 1 && !args[0].equals("confirm", ignoreCase = true) && !args[0].equals("check", ignoreCase = true))) {
            s.sendMessage("§6 ▪ §7Usage: §e/${getParent().getName()} ${getSubCommandName()} [confirm]")
            return true
        }
        if (!busy.compareAndSet(false, true)) {
            s.sendMessage("§6 ▪ §cAn update check or download is already in progress.")
            return true
        }

        val confirm = args.size == 1 && args[0].equals("confirm", ignoreCase = true)
        val currentVersion = BedWars.plugin.description.version
        s.sendMessage(
            if (confirm) "§6 ▪ §7Checking latest release and downloading update..."
            else "§6 ▪ §7Checking for BedWars1058 updates..."
        )

        Bukkit.getScheduler().runTaskAsynchronously(BedWars.plugin, Runnable {
            try {
                val release = fetchLatestRelease(currentVersion)
                val cmp = compareVersions(release.version, currentVersion)
                if (cmp <= 0) {
                    sendSync {
                        s.sendMessage("§6 ▪ §aBedWars1058 is up to date! §7(current: §f$currentVersion§7, latest: §f${release.tag}§7)")
                    }
                    return@Runnable
                }
                if (!confirm) {
                    sendSync {
                        s.sendMessage("§6 ▪ §eUpdate available: §a${release.tag} §7(current: §f$currentVersion§7)")
                        if (release.assetUrl != null) {
                            val cmd = "/${getParent().getName()} ${getSubCommandName()} confirm"
                            if (s is Player) {
                                s.spigot().sendMessage(
                                    Misc.msgHoverClick(
                                        "§6 ▪ §7Click here or run §e$cmd §7to download §f${release.assetName}§7.",
                                        "§eClick to prepare §f$cmd",
                                        cmd,
                                        ClickEvent.Action.SUGGEST_COMMAND
                                    )
                                )
                            } else {
                                s.sendMessage("§6 ▪ §7Run §e$cmd §7to download §f${release.assetName}§7.")
                            }
                        } else {
                            s.sendMessage("§6 ▪ §cRelease ${release.tag} does not include a .jar asset yet.")
                        }
                    }
                    return@Runnable
                }

                val assetUrl = release.assetUrl
                val assetName = release.assetName
                if (assetUrl == null || assetName == null) {
                    sendSync { s.sendMessage("§6 ▪ §cRelease ${release.tag} has no .jar asset to download.") }
                    return@Runnable
                }

                val destination = downloadUpdate(assetUrl, assetName, currentVersion)
                sendSync {
                    s.sendMessage("§6 ▪ §aDownloaded §f$assetName §ato §f${destination.path}§a.")
                    s.sendMessage("§6 ▪ §eRestart the server to apply BedWars1058 ${release.tag}.")
                }
            } catch (t: Throwable) {
                BedWars.plugin.logger.warning("Update failed: ${t.javaClass.simpleName}: ${t.message}")
                sendSync {
                    s.sendMessage("§6 ▪ §cUpdate failed: §7${t.message ?: t.javaClass.simpleName}")
                }
            } finally {
                busy.set(false)
            }
        })
        return true
    }

    override fun getTabComplete(): MutableList<String>? = mutableListOf("confirm")

    override fun canSee(sender: CommandSender, api: com.andrei1058.bedwars.api.BedWars): Boolean {
        if (sender is Player) {
            if (Arena.isInArena(sender) || SetupSession.isInSetupSession(sender.uniqueId)) return false
        }
        return hasPermission(sender)
    }

    init {
        setPriority(12)
        showInList(true)
        setPermission(Permissions.PERMISSION_UPDATE)
        setDisplayInfo(
            Misc.msgHoverClick(
                "§6 ▪ §7/${getParent().getName()} ${getSubCommandName()}       §8 - §echeck for updates",
                "§fCheck GitHub Releases for a newer version.\n§7Usage: /${getParent().getName()} ${getSubCommandName()} [confirm]",
                "/${getParent().getName()} ${getSubCommandName()}",
                ClickEvent.Action.RUN_COMMAND
            )
        )
    }

    private data class ReleaseInfo(
        val tag: String,
        val version: String,
        val assetName: String?,
        val assetUrl: String?
    )

    companion object {
        private const val LATEST_RELEASE_URL = "https://api.github.com/repos/enVIdCodeSandbox/BedWars1058/releases/latest"
        private const val TIMEOUT_MS = 15_000
        private const val MAX_REDIRECTS = 5
        private val busy = AtomicBoolean(false)

        private fun sendSync(action: () -> Unit) {
            Bukkit.getScheduler().runTask(BedWars.plugin, Runnable { action() })
        }

        private fun fetchLatestRelease(userAgentVersion: String): ReleaseInfo {
            val conn = openConnection(LATEST_RELEASE_URL, "application/vnd.github+json", userAgentVersion)
            try {
                val status = conn.responseCode
                if (status != HttpURLConnection.HTTP_OK) {
                    throw IOException("GitHub API returned HTTP $status")
                }
                val body = conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                @Suppress("DEPRECATION")
                val json: JsonObject = JsonParser().parse(body).asJsonObject
                val tag = json.get("tag_name")?.asString?.trim()
                    ?: throw IOException("Release response missing tag_name")
                val version = tag.removePrefix("v").removePrefix("V")

                var bestName: String? = null
                var bestUrl: String? = null
                val assets = json.getAsJsonArray("assets")
                if (assets != null) {
                    for (element in assets) {
                        val asset = element.asJsonObject
                        val name = asset.get("name")?.asString ?: continue
                        val url = asset.get("browser_download_url")?.asString ?: continue
                        if (!name.endsWith(".jar", ignoreCase = true)) continue
                        if (bestUrl == null || name.startsWith("bedwars-plugin", ignoreCase = true)) {
                            bestName = name
                            bestUrl = url
                            if (name.startsWith("bedwars-plugin", ignoreCase = true)) break
                        }
                    }
                }
                return ReleaseInfo(tag, version, bestName, bestUrl)
            } finally {
                conn.disconnect()
            }
        }

        private fun downloadUpdate(assetUrl: String, assetName: String, userAgentVersion: String): File {
            val updateDir = Bukkit.getUpdateFolderFile()
            if (!updateDir.exists() && !updateDir.mkdirs()) {
                throw IOException("Could not create update directory: ${updateDir.path}")
            }

            val targetName = runningPluginJarName() ?: assetName
            val destination = File(updateDir, targetName)
            val tempFile = File(updateDir, "$targetName.part")
            if (tempFile.exists()) tempFile.delete()

            val conn = openConnection(assetUrl, "application/octet-stream", userAgentVersion)
            try {
                val status = conn.responseCode
                if (status != HttpURLConnection.HTTP_OK) {
                    throw IOException("Download returned HTTP $status")
                }
                conn.inputStream.use { input ->
                    tempFile.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
            } finally {
                conn.disconnect()
            }

            try {
                JarFile(tempFile).use { jar ->
                    if (jar.getJarEntry("plugin.yml") == null) {
                        throw IOException("Downloaded jar does not contain plugin.yml")
                    }
                }
                Files.move(tempFile.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
            } catch (t: Throwable) {
                tempFile.delete()
                throw t
            }
            return destination
        }

        private fun runningPluginJarName(): String? = try {
            val file = File(BedWars::class.java.protectionDomain.codeSource.location.toURI())
            if (file.isFile && file.name.endsWith(".jar", ignoreCase = true)) file.name else null
        } catch (_: Throwable) {
            null
        }

        private fun openConnection(rawUrl: String, accept: String, userAgentVersion: String): HttpURLConnection {
            var currentUrl = rawUrl
            for (hop in 0..MAX_REDIRECTS) {
                val conn = (URI.create(currentUrl).toURL().openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = TIMEOUT_MS
                    readTimeout = TIMEOUT_MS
                    setRequestProperty("Accept", accept)
                    setRequestProperty("User-Agent", "BedWars1058/$userAgentVersion")
                }
                val code = conn.responseCode
                if (code == HttpURLConnection.HTTP_MOVED_PERM ||
                    code == HttpURLConnection.HTTP_MOVED_TEMP ||
                    code == HttpURLConnection.HTTP_SEE_OTHER ||
                    code == 307 || code == 308
                ) {
                    val next = conn.getHeaderField("Location")
                    conn.disconnect()
                    if (next.isNullOrBlank()) throw IOException("Redirect without Location header from $currentUrl")
                    currentUrl = URI.create(currentUrl).resolve(next).toString()
                    continue
                }
                return conn
            }
            throw IOException("Too many redirects while fetching $rawUrl")
        }

        /**
         * Compares version strings like `26.34` and `26.33-SNAPSHOT`.
         * Returns positive if `left` > `right`, 0 if equal, negative if `left` < `right`.
         */
        internal fun compareVersions(left: String, right: String): Int {
            val cleanLeft = left.trim().removePrefix("v").removePrefix("V")
            val cleanRight = right.trim().removePrefix("v").removePrefix("V")
            val leftParts = cleanLeft.substringBefore('-').split('.')
            val rightParts = cleanRight.substringBefore('-').split('.')
            val maxLen = maxOf(leftParts.size, rightParts.size)
            for (i in 0 until maxLen) {
                val l = leftParts.getOrNull(i)?.toIntOrNull() ?: 0
                val r = rightParts.getOrNull(i)?.toIntOrNull() ?: 0
                if (l != r) return l.compareTo(r)
            }
            val leftPre = cleanLeft.contains('-')
            val rightPre = cleanRight.contains('-')
            if (leftPre != rightPre) {
                // A release (26.34) is newer than its pre-release/snapshot (26.34-SNAPSHOT).
                return if (leftPre) -1 else 1
            }
            return cleanLeft.lowercase(Locale.ROOT).compareTo(cleanRight.lowercase(Locale.ROOT))
        }
    }
}
