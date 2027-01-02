package `fun`.fpa.repo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RepoIntegrityPolicyTest {
    private val base = "https://repo.fpfast.top/repo/file/"

    @Test
    fun buildsEncodedRepositoryUrl() {
        assertEquals(
            base + "com.example.module/1-1.0/PickerHook-26.12.apk",
            RepoIntegrityPolicy.buildFileUrl(base, "com.example.module", "1-1.0", "PickerHook-26.12.apk")
        )
        assertEquals(
            base + "com.example.module/1-1.0/My%20Module.apk",
            RepoIntegrityPolicy.buildFileUrl(base, "com.example.module", "1-1.0", "My Module.apk")
        )
    }

    @Test
    fun rejectsTraversalAndUnsafeSegments() {
        assertFalse(RepoIntegrityPolicy.isSafeSegment(""))
        assertFalse(RepoIntegrityPolicy.isSafeSegment("."))
        assertFalse(RepoIntegrityPolicy.isSafeSegment(".."))
        assertFalse(RepoIntegrityPolicy.isSafeSegment("../secret"))
        assertFalse(RepoIntegrityPolicy.isSafeSegment("a/b"))
        assertFalse(RepoIntegrityPolicy.isSafeSegment("a\\b"))
        assertFalse(RepoIntegrityPolicy.isSafeSegment("a\u0001b"))
        assertTrue(RepoIntegrityPolicy.isSafeSegment("PickerHook-26.12.apk"))
        assertTrue(runCatching { RepoIntegrityPolicy.buildFileUrl(base, "pkg", "1", "../x.apk") }.isFailure)
        assertTrue(runCatching { RepoIntegrityPolicy.buildFileUrl("http://repo", "pkg", "1", "a.apk") }.isFailure)
        assertTrue(runCatching { RepoIntegrityPolicy.buildFileUrl("https://evil.example/", "pkg", "1", "a.apk") }.isFailure)
    }

    @Test
    fun validatesOptionalSha256() {
        assertTrue(RepoIntegrityPolicy.isValidSha256("a".repeat(64)))
        assertTrue(RepoIntegrityPolicy.isValidSha256("0123456789abcdef".repeat(4)))
        assertFalse(RepoIntegrityPolicy.isValidSha256(""))
        assertFalse(RepoIntegrityPolicy.isValidSha256("A".repeat(64)))
        assertFalse(RepoIntegrityPolicy.isValidSha256("g".repeat(64)))
        assertFalse(RepoIntegrityPolicy.isValidSha256("a".repeat(63)))
    }
}
