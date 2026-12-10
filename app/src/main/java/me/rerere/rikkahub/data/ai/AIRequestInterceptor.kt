package me.rerere.rikkahub.data.ai

import okhttp3.Interceptor
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.Buffer

class AIRequestInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        // 本项目：读取并剥离内部输入转义标记头，绝不把内部头透传给上游
        val escapeModeHeader = request.header(InputEscape.HEADER_NAME)
        if (escapeModeHeader == null) {
            return chain.proceed(request)
        }

        val cleanedBuilder = request.newBuilder().removeHeader(InputEscape.HEADER_NAME)
        val body = request.body
        val mode = InputEscapeMode.parseEnabled(escapeModeHeader)
        if (body != null && (mode == InputEscapeMode.JSON_ESCAPE || mode == InputEscapeMode.FULL_ARMOR)) {
            val contentType = body.contentType()
            val isJson = contentType?.subtype?.contains("json", ignoreCase = true) == true
            if (isJson) {
                val buffer = Buffer()
                body.writeTo(buffer)
                val rawJson = buffer.readUtf8()
                val escapedJson = InputEscape.escapeJsonNonAscii(rawJson)
                if (escapedJson !== rawJson) {
                    cleanedBuilder.method(request.method, escapedJson.toRequestBody(contentType))
                }
            }
        }
        return chain.proceed(cleanedBuilder.build())
    }
}
