package `fun`.fpa.repo

import org.junit.Assert.assertEquals
import org.junit.Test

class RepoCacheSanitizeTest {

    @Test
    fun dropsBlankPackagesAndDuplicates() {
        val first = RepoData.ModuleInfo().apply {
            pkg = " com.example.module "
            desc = "first"
        }
        val duplicate = RepoData.ModuleInfo().apply {
            pkg = "com.example.module"
            desc = "duplicate"
        }
        val blank = RepoData.ModuleInfo().apply {
            pkg = "   "
        }
        val valid = RepoData.ModuleInfo().apply {
            pkg = "com.example.other"
            desc = "valid"
        }

        val result = RepoCache.sanitizeModules(listOf(first, duplicate, blank, null, valid))

        assertEquals(listOf("com.example.module", "com.example.other"), result.map { it.pkg })
        assertEquals("first", result[0].desc)
        assertEquals("valid", result[1].desc)
    }
}
