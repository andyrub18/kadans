package app.kadans.desktop

import java.io.File

/**
 * Whether this computer's package manager brings Kadans' updates: the .deb and the .rpm register Kadans' repository
 * (`tools/release/linux_repos.py`, DEPLOYMENT → The Linux update channels), and the person may have turned it off or
 * deleted it since. Read each time it matters: a file edited while Kadans runs counts at the next check.
 */
object LinuxChannel {
    private const val APT = "etc/apt/sources.list.d/kadans.sources"
    private const val DNF = "etc/yum.repos.d/kadans.repo"
    private const val ZYPP = "etc/zypp/repos.d/kadans.repo"

    fun active(root: File = File("/")): Boolean = runCatching {
        // openSUSE has zypper's copy beside the .rpm's own file, which zypper never reads.
        val rpm = if (File(root, "etc/zypp").isDirectory) ZYPP else DNF
        on(File(root, APT), "enabled:") || on(File(root, rpm), "enabled=")
    }.getOrDefault(false)

    /** On unless its own line says otherwise, as apt, dnf and zypper read it. */
    private fun on(file: File, setting: String): Boolean {
        if (!file.isFile) return false
        val said = file.readLines().map { it.replace(" ", "").lowercase() }.lastOrNull { it.startsWith(setting) }
        return said?.removePrefix(setting) !in OFF
    }

    private val OFF = setOf("no", "false", "0", "off", "without", "disable")
}
