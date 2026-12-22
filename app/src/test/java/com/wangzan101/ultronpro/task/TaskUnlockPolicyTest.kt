package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.core.run.ChannelPeer
import com.wangzan101.ultronpro.core.run.RunOrigin
import com.wangzan101.ultronpro.telegram.TelegramChannel
import com.wangzan101.ultronpro.wechat.WechatChannel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskUnlockPolicyTest {
    private val peer = ChannelPeer(WechatChannel.ID, "owner", "thread")

    /** Only the channel declaration in [unlocking] can be unlocked, and the judgment is left to [check]; other channels are null. */
    private fun channels(vararg unlocking: String, check: (ChannelPeer) -> Boolean): (String) -> ((ChannelPeer) -> Boolean)? =
        { id -> check.takeIf { id in unlocking } }

    private val noChannel: (String) -> ((ChannelPeer) -> Boolean)? = { error("must not ask any channel") }

    @Test fun scheduledTasksKeepUnlockWithoutResolvingAnyChannel() {
        val authorized = taskUnlockAuthorization(RunOrigin.Trigger, null, channelUnlock = noChannel)
        assertTrue(requireNotNull(authorized).invoke())
    }

    @Test fun otherTaskOriginsCannotUseChannelPermission() {
        for (origin in listOf(RunOrigin.Ui, RunOrigin.Mcp, RunOrigin.Child)) {
            assertNull(taskUnlockAuthorization(origin, peer, channelUnlock = noChannel))
        }
    }

    @Test fun channelsThatDoNotDeclareUnlockNeverReadPermission() {
        val canUnlock = channels(WechatChannel.ID) { error("only the declaring channel may be asked") }
        for (candidate in listOf(null, peer.copy(channelId = "local"), peer.copy(channelId = "mcp"), peer.copy(channelId = "other"))) {
            assertNull(taskUnlockAuthorization(RunOrigin.Channel, candidate, unlockEnabled = { true }, channelUnlock = canUnlock))
        }
    }

    /** Can you unlock the channel's own statement without looking at whether the channel id is worth a few deaths: any channel that you have declared is going according to your authority. */
    @Test fun anyDeclaringChannelAuthorizesByItsOwnPermission() {
        for (id in listOf(WechatChannel.ID, TelegramChannel.ID, "future-channel")) {
            val channelPeer = ChannelPeer(id, "owner", "thread")
            val checked = mutableListOf<ChannelPeer>()
            val authorized = taskUnlockAuthorization(RunOrigin.Channel, channelPeer, unlockEnabled = { true },
                channelUnlock = channels(id) { checked += it; true })
            assertTrue(requireNotNull(authorized).invoke())
            assertEquals(listOf(channelPeer, channelPeer), checked)
        }
    }

    @Test fun grantingPermissionLaterDoesNotChangeAManualWaitIntoAnUnlockAttempt() {
        var allowed = false
        var checks = 0
        val canUnlock = channels(WechatChannel.ID) { checks++; allowed }
        val waitingTask = taskUnlockAuthorization(RunOrigin.Channel, peer, unlockEnabled = { true }, channelUnlock = canUnlock)
        assertNull(waitingTask)
        assertEquals(1, checks)

        allowed = true
        assertNull(waitingTask)
        assertEquals(1, checks)
        val nextTask = taskUnlockAuthorization(RunOrigin.Channel, peer, unlockEnabled = { true }, channelUnlock = canUnlock)
        assertTrue(requireNotNull(nextTask).invoke())
    }

    /** Both interface tasks and tasks handed over by the computer follow the same switch: the judgment lambda is rechecked every time it is called, and the value at the moment of running is not cached. */
    @Test fun uiAndMcpTasksFollowTheOneUnlockSwitchInRealTime() {
        for (origin in listOf(RunOrigin.Ui, RunOrigin.Mcp)) {
            assertNull(taskUnlockAuthorization(origin, null, unlockEnabled = { false }, channelUnlock = noChannel))
            var on = true
            var checks = 0
            val authorized = requireNotNull(taskUnlockAuthorization(origin, null, unlockEnabled = { checks++; on }, channelUnlock = noChannel))
            assertTrue(authorized())
            on = false
            assertFalse(authorized())
            on = true
            assertTrue(authorized())
            assertEquals(4, checks)
        }
    }

    /** The tasks handed over by the chat software also depend on this switch: when it is turned off, the channel will not unlock it even if it recognizes the person, and it will not be unlocked immediately after running. */
    @Test fun channelTasksAlsoFollowTheOneUnlockSwitch() {
        assertNull(taskUnlockAuthorization(RunOrigin.Channel, peer, unlockEnabled = { false },
            channelUnlock = channels(WechatChannel.ID) { true }))
        var on = true
        val authorized = requireNotNull(taskUnlockAuthorization(RunOrigin.Channel, peer, unlockEnabled = { on },
            channelUnlock = channels(WechatChannel.ID) { true }))
        assertTrue(authorized())
        on = false
        assertFalse(authorized())
    }

    @Test fun childTasksStayUnauthorizedWhateverTheSwitchSays() {
        assertNull(taskUnlockAuthorization(RunOrigin.Child, null, unlockEnabled = { true }, channelUnlock = noChannel))
    }

    @Test fun authorizedChannelTaskRechecksItsPeerAfterPermissionIsRevoked() {
        for (channelPeer in listOf(peer, ChannelPeer(TelegramChannel.ID, "12345", "12345"))) {
            var allowed = true
            val checkedPeers = mutableListOf<ChannelPeer?>()
            val authorized = requireNotNull(taskUnlockAuthorization(RunOrigin.Channel, channelPeer, unlockEnabled = { true },
                channelUnlock = channels(channelPeer.channelId) { checkedPeers += it; allowed }))
            assertEquals(listOf(channelPeer), checkedPeers)
            assertTrue(authorized())

            allowed = false
            assertFalse(authorized())
            assertEquals(listOf(channelPeer, channelPeer, channelPeer), checkedPeers)
        }
    }
}
