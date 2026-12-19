package dev.repovault

import java.io.File
import org.eclipse.jgit.api.Git
import org.junit.*
import org.junit.rules.TemporaryFolder

class GitTransferTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun publicHttpsClone() {
        Assume.assumeTrue(System.getenv("REPOVAULT_NETWORK_TEST") == "1")
        val remote = parseRemote("https://github.com/octocat/Hello-World.git")
        for (shallow in listOf(true, false)) {
            val dir = temp.newFolder()
            val req = CloneRequest(remote, dir.parentFile!!, dir.name, "", shallow, "", "", false)
            var bytes = 0L
            GitTransfer(req, "", { false }) { bytes = it.bytes }.cloneInto(dir)
            Assert.assertTrue(bytes > 0)
            Assert.assertTrue(File(dir, "README").isFile)
            Git.open(dir).use { git ->
                Assert.assertEquals("master", git.repository.branch)
                val history = git.log().call().count()
                Assert.assertTrue(if (shallow) history == 1 else history > 1)
                Assert.assertTrue(git.status().call().isClean)
            }
        }
    }
}
