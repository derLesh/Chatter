package me.lesh.chatter.testing

import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

internal fun Interceptor.Chain.answer(body: String, code: Int = 200): Response =
    Response.Builder().request(request()).protocol(Protocol.HTTP_1_1).code(code).message("")
        .body(body.toResponseBody("application/json".toMediaType())).build()
