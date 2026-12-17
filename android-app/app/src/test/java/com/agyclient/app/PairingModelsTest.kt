package com.agyclient.app

import com.agyclient.app.data.AccountVaultCodec
import com.agyclient.app.data.AuthMode
import com.agyclient.app.data.AuthSession
import com.agyclient.app.data.OutboxDeliveryState
import com.agyclient.app.data.OutboxMessage
import com.agyclient.app.data.RemoteHostRepository
import com.agyclient.app.data.SendDispatchMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class PairingModelsTest {

    @Test
    fun parsesOfficialShareLinkWithConversation() {
        val url = "https://antigravity.google.com/r/7bff985b-5398-4f89-8fe0-b2ad88085418-v2?p=c%2Fe9c3373a"
        val parsed = RemoteHostRepository.parseRemoteLink(url)
        assertNotNull(parsed)
        assertEquals("7bff985b-5398-4f89-8fe0-b2ad88085418-v2", parsed!!.instanceId)
        assertEquals("https://antigravity.google.com", parsed.baseOrigin)
        assertEquals(url, parsed.originalUrl)
    }

    @Test
    fun parsesDashboardRootAndAutoPrependsHttps() {
        val parsed = RemoteHostRepository.parseRemoteLink("antigravity.google.com")
        assertNotNull(parsed)
        assertEquals("https://antigravity.google.com", parsed!!.baseOrigin)
        assertEquals("https://antigravity.google.com", parsed.originalUrl)
        assertNull(parsed.instanceId)
    }

    @Test
    fun parsesBareInstanceUuid() {
        val uuid = "7bff985b-5398-4f89-8fe0-b2ad88085418-v2"
        val parsed = RemoteHostRepository.parseRemoteLink(uuid)
        assertNotNull(parsed)
        assertEquals(uuid, parsed!!.instanceId)
        assertEquals("https://antigravity.google.com/r/$uuid", parsed.originalUrl)
    }

    @Test
    fun parsesAccountChooserContinueLinkAndExtractsEmailHint() {
        val url = "https://accounts.google.com/AccountChooser?Email=drqfortest%40gmail.com&continue=https%3A%2F%2Fantigravity.google.com%2Fr%2F7bff985b-5398-4f89-8fe0-b2ad88085418-v2"
        val parsed = RemoteHostRepository.parseRemoteLink(url)
        assertNotNull(parsed)
        assertEquals("7bff985b-5398-4f89-8fe0-b2ad88085418-v2", parsed!!.instanceId)
        assertEquals("https://antigravity.google.com", parsed.baseOrigin)
        assertEquals("https://antigravity.google.com/r/7bff985b-5398-4f89-8fe0-b2ad88085418-v2", parsed.originalUrl)
        assertEquals("drqfortest@gmail.com", parsed.emailHint)
    }

    @Test
    fun rejectsAccountChooserWithoutValidContinueTarget() {
        val parsed = RemoteHostRepository.parseRemoteLink("https://accounts.google.com/AccountChooser?Email=test%40gmail.com")
        assertNull(parsed)
    }

    @Test
    fun rejectsNonAntigravityHost() {
        val parsed = RemoteHostRepository.parseRemoteLink("https://example.com/r/123")
        assertNull(parsed)
    }

    @Test
    fun multiAccountVaultUpsertSwitchRemoveRoundtrip() {
        val acc1 = AuthSession(
            email = "one@gmail.com",
            mode = AuthMode.OAUTH_PKCE,
            accessToken = "ya29.token1",
            refreshToken = "1//refresh1"
        )
        val acc2 = AuthSession(
            email = "drqfortest@gmail.com",
            mode = AuthMode.OAUTH_PKCE,
            accessToken = "ya29.token2",
            refreshToken = "1//refresh2"
        )
        var vault = AccountVaultCodec.upsert(emptyList(), acc1)
        vault = AccountVaultCodec.upsert(vault, acc2)
        // Updating acc1 with fresh token preserves 2 entries total without duplication
        vault = AccountVaultCodec.upsert(vault, acc1.copy(accessToken = "ya29.token1_refreshed"))
        assertEquals(2, vault.size)

        val raw = AccountVaultCodec.serialize(vault)
        val restored = AccountVaultCodec.deserialize(raw)
        assertEquals(2, restored.size)
        val matched = AccountVaultCodec.findByEmail(restored, "DRQFORTEST@GMAIL.COM")
        assertNotNull(matched)
        assertEquals("ya29.token2", matched!!.accessToken)

        val afterRemove = AccountVaultCodec.remove(restored, matched.accountKey())
        assertEquals(1, afterRemove.size)
        assertEquals("one@gmail.com", afterRemove[0].email)
    }

    @Test
    fun outboxMessageSupportsQueueAndSteerDispatchModes() {
        val queued = OutboxMessage(
            id = "m1",
            clientMessageId = "c1",
            cascadeId = "cas-1",
            instanceUuid = "inst-1",
            promptText = "follow-up check",
            modelEnum = null,
            dispatchMode = SendDispatchMode.QUEUE,
            deliveryState = OutboxDeliveryState.QUEUED_WAIT_IDLE
        )
        assertEquals(SendDispatchMode.QUEUE, queued.dispatchMode)
        assertEquals(OutboxDeliveryState.QUEUED_WAIT_IDLE, queued.deliveryState)
    }
}
