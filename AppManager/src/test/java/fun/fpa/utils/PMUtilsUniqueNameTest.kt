package `fun`.fpa.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PMUtilsUniqueNameTest {

    @Test
    fun collisionFallsBackToIncrementedSuffix() {
        val used = hashSetOf("base.apk", "2_1_base.apk")
        val name = PMUtils.uniqueFileName("base.apk", 2, used)
        assertEquals("2_2_base.apk", name)
        assertTrue(used.contains(name))
    }

    @Test
    fun duplicateSplitNamesRemainUnique() {
        val used = hashSetOf<String>()
        val first = PMUtils.uniqueFileName("split_config.apk", 0, used)
        val second = PMUtils.uniqueFileName("split_config.apk", 1, used)
        val third = PMUtils.uniqueFileName("split_config.apk", 2, used)
        assertEquals("split_config.apk", first)
        assertEquals("1_1_split_config.apk", second)
        assertEquals("2_1_split_config.apk", third)
        assertEquals(3, used.size)
    }
}
