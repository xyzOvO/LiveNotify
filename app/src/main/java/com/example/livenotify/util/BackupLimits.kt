package com.example.livenotify.util

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

/**
 * 备份文件的输入上限（纯 JVM 实现，单元测试可直接调用）。
 *
 * 设置页从 contentResolver 拿到的是不可信的 InputStream：直接 readBytes()
 * 遇到超大文件会把整份塞进堆里，OOM 会直接杀进程。这里改为流式读取，
 * 到上限就抛 [TooLarge] 并停止，不再继续分配内存。
 */
object BackupLimits {
    /** 2 MiB，与 Http.MAX_BODY_BYTES / WidgetAvatarPolicy.MAX_DOWNLOAD_BYTES 口径一致 */
    const val MAX_BACKUP_BYTES = 2 * 1024 * 1024

    class TooLarge(message: String) : IOException(message)

    /**
     * 最多读 [max] 字节并按 UTF-8 解码；超出立即抛 [TooLarge]。
     * 不关闭 [source]——由调用方在 use {} 里负责关闭。
     */
    fun readBounded(source: InputStream, max: Int = MAX_BACKUP_BYTES): String {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        while (true) {
            val remaining = max - out.size()
            if (remaining <= 0) {
                // 只有确实还有数据才算超限；刚好等于上限的文件照常放行
                if (source.read() != -1) throw TooLarge("备份文件超过 ${max / 1024 / 1024}MB，无法导入")
                break
            }
            val n = source.read(buffer, 0, minOf(buffer.size, remaining))
            if (n < 0) break
            if (n > 0) out.write(buffer, 0, n)
        }
        return out.toString(Charsets.UTF_8.name())
    }
}
