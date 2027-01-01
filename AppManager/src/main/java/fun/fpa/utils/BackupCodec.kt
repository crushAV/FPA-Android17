package `fun`.fpa.utils

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/** 备份校验和编码：键排序的规范化 JSON + SHA-256，纯 JVM 逻辑便于单元测试。 */
object BackupCodec {
    fun checksum(payload: JSONObject): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val bytes = digest.digest(canonicalize(payload).toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
    }

    /** 键排序的规范化 JSON，保证重新序列化后校验和稳定。 */
    fun canonicalize(value: Any?): String {
        return when (value) {
            null, JSONObject.NULL -> "null"
            is JSONObject -> {
                val keys = value.keys().asSequence().toList().sorted()
                keys.joinToString(separator = ",", prefix = "{", postfix = "}") { key ->
                    JSONObject.quote(key) + ":" + canonicalize(value.get(key))
                }
            }
            is JSONArray -> {
                val parts = ArrayList<String>(value.length())
                for (i in 0 until value.length()) parts.add(canonicalize(value.get(i)))
                parts.joinToString(separator = ",", prefix = "[", postfix = "]")
            }
            is String -> JSONObject.quote(value)
            is Number, is Boolean -> value.toString()
            else -> JSONObject.quote(value.toString())
        }
    }
}
