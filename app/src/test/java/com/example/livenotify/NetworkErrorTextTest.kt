package com.example.livenotify

import com.example.livenotify.net.describeNetworkError
import com.example.livenotify.net.describeNetworkMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException

/**
 * 网络异常文案必须全是中文；测试数据全为虚构示例，不联真网。
 */
class NetworkErrorTextTest {

    private fun assertChinese(text: String) {
        assertFalse("文案里不应残留英文异常: $text", text.any { it in 'a'..'z' || it in 'A'..'Z' && it != 'H' && it != 'T' && it != 'P' })
    }

    @Test
    fun dnsFailureFromDouyuIsChinese() {
        val t = UnknownHostException("Unable to resolve host \"open.douyucdn.cn\": No address associated with hostname")
        assertEquals("域名解析失败，请检查网络或 VPN/代理设置", describeNetworkError(t))
    }

    @Test
    fun dnsFailureFromBilibiliIsChinese() {
        val t = UnknownHostException("Unable to resolve host \"api.live.bilibili.com\": No address associated with hostname")
        val msg = describeNetworkError(t)
        assertEquals("域名解析失败，请检查网络或 VPN/代理设置", msg)
        assertFalse(msg.contains("Unable"))
    }

    @Test
    fun plainHostNameUnknownStillMapsToDnsHint() {
        // 有些 ROM 只带主机名、不带 "Unable to resolve host" 前缀
        assertEquals("域名解析失败，请检查网络或 VPN/代理设置", describeNetworkError(UnknownHostException("open.douyucdn.cn")))
    }

    @Test
    fun timeoutConnectAndRouteErrorsAreChinese() {
        assertEquals("连接超时，请稍后重试", describeNetworkError(SocketTimeoutException("timeout")))
        assertEquals("无法连接服务器，请检查网络", describeNetworkError(ConnectException("Failed to connect to api.live.bilibili.com/1.2.3.4:443")))
        assertEquals("网络不可达，请检查网络", describeNetworkError(NoRouteToHostException("No route to host")))
        assertEquals("安全连接失败，请检查系统时间或网络环境", describeNetworkError(SSLHandshakeException("Chain validation failed")))
    }

    @Test
    fun plainEnglishMessagesFromOkHttpAreTranslated() {
        assertEquals("域名解析失败，请检查网络或 VPN/代理设置", describeNetworkMessage("Unable to resolve host \"api.live.bilibili.com\": No address associated with hostname"))
        assertEquals("连接超时，请稍后重试", describeNetworkMessage("timeout"))
        assertEquals("连接已中断，请稍后重试", describeNetworkMessage("unexpected end of stream"))
        assertEquals("连接已中断，请稍后重试", describeNetworkMessage("Connection reset"))
    }

    @Test
    fun httpStatusMessagesAreTranslated() {
        assertEquals("请求过于频繁（HTTP 429），稍后会自动重试", describeNetworkMessage("HTTP 429"))
        assertEquals("请求被拒绝（HTTP 403），请检查链接或 Cookie", describeNetworkMessage("HTTP 403"))
        assertEquals("服务器暂时异常（HTTP 502），稍后会自动重试", describeNetworkMessage("HTTP 502"))
    }

    @Test
    fun ownChineseMessagesAreKeptAndEmptyFallsBackToChinese() {
        assertEquals("网络异常，请稍后重试", describeNetworkMessage("空响应 @ https://example.invalid/x"))
        assertEquals("接口返回 直播间不存在", describeNetworkMessage("接口返回 直播间不存在"))
        assertEquals("网络异常，请稍后重试", describeNetworkMessage(null))
        assertEquals("网络异常，请稍后重试", describeNetworkMessage("  "))
        assertEquals("网络异常，请稍后重试", describeNetworkError(IOException("some unexpected english failure")))
        // 中英混合的接口报错不能整段放行
        assertEquals("网络异常，请稍后重试", describeNetworkMessage("OK 直播间不存在 error"))
        assertEquals("网络异常，请稍后重试", describeNetworkMessage("OK Not Found"))
    }
}
