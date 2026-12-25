package com.asanee.ffi

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

expect fun tempDir(): String

private class Memory : SecretStore {
    val removed = mutableListOf<String>()
    override fun put(key: String, value: String) = Unit
    override fun get(key: String): String? = null
    override fun remove(key: String) {
        removed += key
    }
}

/** The real Rust library behind the generated bindings, without a network. */
class BridgeTest {
    private val path = "${tempDir()}/asanee-${Random.nextLong().toULong()}.db"

    @Test
    fun aNewDatabaseIsEmptyAndKeepsPreferences() {
        val first = Asanee.open(path, Memory())
        assertNull(first.snapshot())
        assertTrue(first.accounts().isEmpty())
        val changed = first.prefs().let { it.copy(hideOnOpen = !it.hideOnOpen, bahtFirst = !it.bahtFirst, notify = true, theme = Theme.LIGHT, language = Language.ENGLISH) }
        first.setPrefs(changed)
        assertEquals(changed, Asanee.open(path, Memory()).prefs())
    }

    @Test
    fun errorsArriveAsTheirOwnTypes() {
        val app = Asanee.open(path, Memory())
        assertFailsWith<AsaneeException.BadConnectionLink> { app.connectNwc("not a link") }
        assertFailsWith<AsaneeException.NotPayable> { app.readPayee("สวัสดี") }
        val dead = assertFailsWith<AsaneeException.Unreachable> { app.checkServer("http://127.0.0.1:1") }
        assertEquals("127.0.0.1:1", dead.host)
    }

    @Test
    fun rustCallsTheSecretStore() {
        val secrets = Memory()
        Asanee.open(path, secrets).disconnect("some-account")
        assertTrue(secrets.removed.isNotEmpty() && secrets.removed.all { "some-account" in it })
    }

    @Test
    fun freeFunctionsWork() {
        assertTrue(looseId().isNotEmpty())
        val code = qr("lightning:LNURL1TEST")
        assertTrue(code != null && code.dark.size == (code.size * code.size).toInt())
    }
}
