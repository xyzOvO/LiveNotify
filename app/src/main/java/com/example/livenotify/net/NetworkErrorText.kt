package com.example.livenotify.net

import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * 把底层网络异常的英文 message 翻成用户看得懂的中文。
 *
 * 只负责「给用户看的那一句」；异常对象本身仍由调用方持有，需要排障时看系统日志。
 * 判定不依赖具体语言环境：先按异常类型，再按 okhttp / JVM 常见英文关键字兜底，
 * 已经是中文的自有文案（如「空响应 @ url」）原样保留。
 */
internal fun describeNetworkError(t: Throwable): String = when (t) {
    is UnknownHostException -> "域名解析失败，请检查网络或 VPN/代理设置"
    is SocketTimeoutException -> "连接超时，请稍后重试"
    is NoRouteToHostException -> "网络不可达，请检查网络"
    is ConnectException -> "无法连接服务器，请检查网络"
    is SSLException -> "安全连接失败，请检查系统时间或网络环境"
    else -> describeNetworkMessage(t.message)
}

/** 纯字符串版本：给只拿得到 message 的调用点（或旧数据）用，方便单测。 */
internal fun describeNetworkMessage(raw: String?): String {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty()) return "网络异常，请稍后重试"

    // HttpStatusException 的 message 固定是「HTTP 403」这种，转成中文再补一句建议
    Regex("^HTTP (\\d{3})$").matchEntire(text)?.let { m ->
        val code = m.groupValues[1]
        return when {
            code == "429" -> "请求过于频繁（HTTP 429），稍后会自动重试"
            code.length == 3 && code[0] == '4' -> "请求被拒绝（HTTP $code），请检查链接或 Cookie"
            else -> "服务器暂时异常（HTTP $code），稍后会自动重试"
        }
    }

    val lower = text.lowercase()
    return when {
        "unable to resolve host" in lower || "no address associated with hostname" in lower ||
            "unknownhost" in lower -> "域名解析失败，请检查网络或 VPN/代理设置"
        "timed out" in lower || "timeout" in lower -> "连接超时，请稍后重试"
        "certificate" in lower || "ssl" in lower || "tls" in lower || "handshake" in lower ->
            "安全连接失败，请检查系统时间或网络环境"
        "network is unreachable" in lower || "no route to host" in lower -> "网络不可达，请检查网络"
        "refused" in lower || "failed to connect" in lower || "failed to host" in lower ->
            "无法连接服务器，请检查网络"
        "reset" in lower || "broken pipe" in lower || "unexpected end of stream" in lower ||
            "connection closed" in lower || "socket closed" in lower || "canceled" in lower ->
            "连接已中断，请稍后重试"
        // 自己写的带 URL 的提示是纯中文，原样展示；
        // 接口返回的中英混合 message（如 "OK 直播间不存在"）不能整段放行，
        // 否则英文接口报错会直接上屏——只有中文占比过半且不含常见英文错误词才放行。
        text.any { it.code in 0x4E00..0x9FFF } &&
            text.count { it.code in 0x4E00..0x9FFF } * 2 >= text.count { !it.isWhitespace() } &&
            !Regex("""\b(error|failed|timeout|not found|invalid|unknown|exception|https?)\b""", RegexOption.IGNORE_CASE)
                .containsMatchIn(text) &&
            !text.contains("@") -> text
        else -> "网络异常，请稍后重试"
    }
}
