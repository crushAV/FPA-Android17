package `fun`.fpa.patch

import `fun`.fpa.utils.BackupCodec
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class BackupCodecTest {
    @Test
    fun checksumIsStableAcrossKeyOrder() {
        val first = JSONObject()
        first.put("b", 1)
        first.put("a", "x")
        val second = JSONObject()
        second.put("a", "x")
        second.put("b", 1)
        assertEquals("{\"a\":\"x\",\"b\":1}", BackupCodec.canonicalize(first))
        assertEquals(BackupCodec.checksum(first), BackupCodec.checksum(second))
        assertEquals(
            "cdab067e9f3beb32d1252cfd63e492592fecbf591b0d08cadb24bb17f3864246",
            BackupCodec.checksum(first)
        )
    }

    @Test
    fun checksumChangesWithValuesAndArrayOrder() {
        val base = JSONObject().put("items", JSONArray().put(1).put(2))
        val same = JSONObject().put("items", JSONArray().put(1).put(2))
        val changed = JSONObject().put("items", JSONArray().put(2).put(1))
        val changedValue = JSONObject().put("items", JSONArray().put(1).put(3))
        assertEquals(BackupCodec.checksum(base), BackupCodec.checksum(same))
        assertNotEquals(BackupCodec.checksum(base), BackupCodec.checksum(changed))
        assertNotEquals(BackupCodec.checksum(base), BackupCodec.checksum(changedValue))
    }

    @Test
    fun canonicalizePreservesNullAndNestedStructures() {
        val obj = JSONObject()
        obj.put("z", JSONObject.NULL)
        obj.put("nested", JSONObject().put("q", true).put("p", "v"))
        obj.put("list", JSONArray().put(JSONObject().put("k", "v")))
        assertEquals(
            "{\"list\":[{\"k\":\"v\"}],\"nested\":{\"p\":\"v\",\"q\":true},\"z\":null}",
            BackupCodec.canonicalize(obj)
        )
    }
}
