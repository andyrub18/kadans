package app.kadans.desktop

import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The files read here are the ones the packages install (`desktopApp/linux`). */
class LinuxChannelTests {
    private val root = createTempDirectory("kadans-channel").toFile()
    private val shipped = File("../desktopApp/linux")

    @AfterTest
    fun clean() {
        root.deleteRecursively()
    }

    private fun install(name: String, path: String, change: (String) -> String = { it }) {
        File(root, path).apply { parentFile.mkdirs() }.writeText(change(File(shipped, name).readText()))
    }

    @Test
    fun no_file_is_no_channel() {
        assertFalse(LinuxChannel.active(root))
        assertFalse(LinuxChannel.active(File(root, "nowhere")))
    }

    @Test
    fun apts_source_counts_until_it_is_turned_off_or_set_aside() {
        val path = "etc/apt/sources.list.d/kadans.sources"
        install("kadans.sources", path)
        assertTrue(LinuxChannel.active(root))

        install("kadans.sources", path) { it.replace("Enabled: yes", "Enabled: no") }
        assertFalse(LinuxChannel.active(root))

        install("kadans.sources", "$path.disabled")
        File(root, path).delete()
        assertFalse(LinuxChannel.active(root))
    }

    @Test
    fun dnfs_repository_counts_until_it_is_turned_off() {
        val path = "etc/yum.repos.d/kadans.repo"
        install("kadans.repo", path)
        assertTrue(LinuxChannel.active(root))

        install("kadans.repo", path) { it.replace("enabled=1", "enabled = 0") }
        assertFalse(LinuxChannel.active(root))
    }

    @Test
    fun on_opensuse_only_zyppers_own_copy_counts() {
        install("kadans.repo", "etc/yum.repos.d/kadans.repo")
        File(root, "etc/zypp/repos.d").mkdirs()
        assertFalse(LinuxChannel.active(root))

        install("kadans.repo", "etc/zypp/repos.d/kadans.repo")
        assertTrue(LinuxChannel.active(root))
    }
}
