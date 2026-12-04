package com.example.livenotify

import com.example.livenotify.util.BackupLimits
import com.example.livenotify.util.BackupFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream

class BackupLimitsTest {

    @Test
    fun `限流读取允许未超限内容`() {
        val text = """{"app":"LiveNotify"}"""
        val bytes = text.toByteArray(Charsets.UTF_8)
        assertEquals(text, BackupLimits.readBounded(ByteArrayInputStream(bytes)))
    }

    @Test
    fun `限流读取超过 2MB 立即报文件大小错误`() {
        val bytes = ByteArray(BackupLimits.MAX_BACKUP_BYTES + 1) { 'x'.code.toByte() }
        try {
            BackupLimits.readBounded(ByteArrayInputStream(bytes))
            fail("超限文件应当被拒绝")
        } catch (e: BackupLimits.TooLarge) {
            assertTrue(e.message!!.contains("2MB"))
        }
    }

    @Test
    fun `限流读取恰好等于上限时不报错`() {
        val bytes = ByteArray(BackupLimits.MAX_BACKUP_BYTES) { 'x'.code.toByte() }
        val out = BackupLimits.readBounded(ByteArrayInputStream(bytes))
        assertEquals(BackupLimits.MAX_BACKUP_BYTES, out.length)
    }
}
