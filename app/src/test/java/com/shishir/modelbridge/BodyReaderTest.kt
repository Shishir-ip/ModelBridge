package com.shishir.modelbridge

import com.shishir.modelbridge.core.BodyReader
import com.shishir.modelbridge.core.ChatAttachment
import com.shishir.modelbridge.core.ChatEngine
import com.shishir.modelbridge.core.ChatMessage
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream

class BodyReaderTest {
    @Test
    fun readExactStopsAtContentLength() {
        // keep-alive style: body followed by nothing (stream would block on EOF read)
        val body = """{"model":"x","messages":[]}"""
        val input = ByteArrayInputStream(body.toByteArray())
        assertEquals(body, BodyReader.readExact(input, body.length.toLong()))
        assertEquals(0, input.available())
    }

    @Test
    fun readExactHandlesPartialReads() {
        val body = "a".repeat(100_000)
        assertEquals(body, BodyReader.readExact(ByteArrayInputStream(body.toByteArray()), body.length.toLong()))
    }

    @Test
    fun readExactZero() {
        assertEquals("", BodyReader.readExact(ByteArrayInputStream(ByteArray(0)), 0))
    }

    @Test
    fun chunkedDecoding() {
        val chunked = "4\r\nWiki\r\n5\r\npedia\r\n0\r\n\r\n"
        assertEquals("Wikipedia", BodyReader.readChunked(ByteArrayInputStream(chunked.toByteArray())))
    }

    @Test
    fun chunkedWithExtensionsAndTrailers() {
        val chunked = "4;ext=1\r\nWiki\r\n5\r\npedia\r\n0\r\nX-Trail: 1\r\n\r\n"
        assertEquals("Wikipedia", BodyReader.readChunked(ByteArrayInputStream(chunked.toByteArray())))
    }

    @Test
    fun dispatchByHeaders() {
        val body = """{"a":1}"""
        assertEquals(body, BodyReader.read(ByteArrayInputStream(body.toByteArray()), mapOf("content-length" to body.length.toString())))
        assertEquals("Wikipedia", BodyReader.read(
            ByteArrayInputStream("4\r\nWiki\r\n5\r\npedia\r\n0\r\n\r\n".toByteArray()),
            mapOf("transfer-encoding" to "chunked")))
        assertEquals("", BodyReader.read(ByteArrayInputStream(ByteArray(0)), emptyMap()))
    }
}

class MultimodalTest {
    @Test
    fun imageAttachmentsBecomeContentParts() {
        val msg = ChatMessage(
            role = "user", content = "What is in this image?",
            attachments = listOf(ChatAttachment("cat.jpg", "image/jpeg", "QUJD", true))
        )
        val req = ChatEngine.buildRequest(listOf(msg), "")
        val m = req["messages"]!!.jsonArray[0].jsonObject
        val content = m["content"]!!.jsonArray
        assertEquals(2, content.size)
        assertEquals("text", content[0].jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("image_url", content[1].jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("data:image/jpeg;base64,QUJD",
            content[1].jsonObject["image_url"]!!.jsonObject["url"]!!.jsonPrimitive.content)
    }

    @Test
    fun imageOnlyMessageWithoutTextIsKept() {
        val msg = ChatMessage(role = "user", content = "",
            attachments = listOf(ChatAttachment("x.png", "image/png", "QUJD", true)))
        val req = ChatEngine.buildRequest(listOf(msg), "")
        assertEquals(1, req["messages"]!!.jsonArray.size)
    }

    @Test
    fun plainMessagesStayStrings() {
        val req = ChatEngine.buildRequest(listOf(ChatMessage(role = "user", content = "hi")), "")
        assertTrue(req["messages"]!!.jsonArray[0].jsonObject["content"] is JsonPrimitive)
    }
}