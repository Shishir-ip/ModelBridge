package com.shishir.modelbridge

import com.shishir.modelbridge.core.ChatEngine
import com.shishir.modelbridge.core.ChatMessage
import com.shishir.modelbridge.core.PortPicker
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class PortPickerTest {
    @Test
    fun candidatesStartWithDesiredThenWalkUp() {
        val c = PortPicker.candidates(8080, tries = 5)
        assertEquals(listOf(8080, 8081, 8082, 8083, 8084), c)
    }

    @Test
    fun candidatesWrapAtMax() {
        val c = PortPicker.candidates(65534, tries = 4)
        assertEquals(listOf(65534, 65535, 1024, 1025), c)
    }

    @Test
    fun candidatesClampInvalidPorts() {
        assertEquals(1024, PortPicker.candidates(80).first())
        assertEquals(65535, PortPicker.candidates(70000).first())
    }

    @Test
    fun candidatesAreUnique() {
        val c = PortPicker.candidates(8080, tries = 40)
        assertEquals(40, c.size)
        assertEquals(40, c.toSet().size)
    }

    @Test
    fun detectsAddressInUse() {
        assertTrue(PortPicker.isAddressInUse(java.net.BindException("Address already in use")))
        assertTrue(PortPicker.isAddressInUse(RuntimeException("bind failed: EADDRINUSE (Address already in use)")))
        assertTrue(PortPicker.isAddressInUse(RuntimeException("outer", java.net.BindException("x"))))
        assertFalse(PortPicker.isAddressInUse(RuntimeException("timeout")))
    }
}

class ChatEngineTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun requestIncludesSystemPromptFirstAndSkipsErrors() {
        val history = listOf(
            ChatMessage(role = "user", content = "hello"),
            ChatMessage(role = "assistant", content = "hi there"),
            ChatMessage(role = "assistant", content = "All keys failed", error = true),
            ChatMessage(role = "assistant", content = ""),
            ChatMessage(role = "user", content = "write code")
        )
        val req = ChatEngine.buildRequest(history, "You are helpful.")
        val msgs = req["messages"]!!.jsonArray
        assertEquals(4, msgs.size)
        assertEquals("system", msgs[0].jsonObject["role"]!!.jsonPrimitive.content)
        assertEquals("You are helpful.", msgs[0].jsonObject["content"]!!.jsonPrimitive.content)
        assertEquals("user", msgs[1].jsonObject["role"]!!.jsonPrimitive.content)
        assertEquals("write code", msgs[3].jsonObject["content"]!!.jsonPrimitive.content)
        assertEquals(true, req["stream"]!!.jsonPrimitive.boolean)
    }

    @Test
    fun requestWithoutSystemPrompt() {
        val req = ChatEngine.buildRequest(listOf(ChatMessage(role = "user", content = "x")), "")
        assertEquals(1, req["messages"]!!.jsonArray.size)
    }

    @Test
    fun titleShortTextUnchanged() {
        assertEquals("Fix my bug", ChatEngine.titleFor("Fix my bug"))
    }

    @Test
    fun titleLongTextTruncated() {
        val long = "Please help me refactor this entire Android application into modules"
        val t = ChatEngine.titleFor(long)
        assertTrue(t.length <= 43)
        assertTrue(t.endsWith("…"))
    }

    @Test
    fun titleCollapsesWhitespace() {
        assertEquals("a b c", ChatEngine.titleFor("  a\n  b\t c  "))
        assertEquals("New chat", ChatEngine.titleFor("   "))
    }
}