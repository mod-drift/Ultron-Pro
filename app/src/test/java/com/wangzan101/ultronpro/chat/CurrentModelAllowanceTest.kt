package com.wangzan101.ultronpro.chat

import com.wangzan101.ultronpro.core.model.Capabilities
import com.wangzan101.ultronpro.core.model.GroupMember
import com.wangzan101.ultronpro.core.model.ListedModel
import com.wangzan101.ultronpro.core.model.ModelGroup
import com.wangzan101.ultronpro.core.model.ModelRole
import com.wangzan101.ultronpro.settings.AesGcmKeyCipher
import com.wangzan101.ultronpro.settings.ModelChoice
import com.wangzan101.ultronpro.settings.Provider
import com.wangzan101.ultronpro.settings.ProviderConfig
import com.wangzan101.ultronpro.settings.ProviderStore
import com.wangzan101.ultronpro.settings.RoleChoices
import com.wangzan101.ultronpro.settings.connect
import com.wangzan101.ultronpro.settings.ensureConfig
import com.wangzan101.ultronpro.settings.saveGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import javax.crypto.KeyGenerator

/** The resolution of the "current model" area of the quantum panel: which path for specific models, model groups and unselected models will follow when this dialogue designates the main model separately. */
class CurrentModelAllowanceTest {
    @get:Rule val tmp = TemporaryFolder()
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    private fun caps(tools: Boolean = true) = Capabilities(toolCalls = tools, vision = false, contextTokens = 64_000, reasoning = false)
    private fun provider(id: String, name: String = id) = Provider(id = id, name = name, kind = ProviderConfig.Kind.OpenAiCompat, baseUrl = "https://$id.example.com")
    private fun config(id: String, providerId: String, name: String = "", model: String = "$id-model") =
        ProviderConfig(id = id, kind = ProviderConfig.Kind.OpenAiCompat, baseUrl = "https://$providerId.example.com", model = model, capabilities = caps(), name = name, providerId = providerId)

    private val providers = listOf(provider("p1", "DeepSeek"), provider("p2", "Kimi"), provider("p3", "Thinking"))

    @Test fun concreteModelShowsItsModelIdAndOnlyItsProvider() {
        // Display calibers consistent with the model in the settings: use model identification; name does not look (configuration of use() is the name of the service provider)
        val info = currentModelAllowance(
            RoleChoices(main = "c1"), listOf(config("c1", "p1", name = "The name of the service provider")), emptyList(), providers,
        )
        assertEquals(CurrentModelAllowance("c1-model", listOf(providers[0])), info)
    }

    @Test fun groupShowsItsNameAndDistinctProvidersOfEnabledMembers() {
        val group = ModelGroup(
            id = "g1", name = "Backup Group", strategy = com.wangzan101.ultronpro.core.model.GroupStrategy.Failover,
            members = listOf(
                GroupMember("c1", enabled = true),
                GroupMember("c2", enabled = true),
                GroupMember("c3", enabled = true),
                GroupMember("c4", enabled = false),
                GroupMember("missing", enabled = true),
            ),
        )
        // c1 and c2 both belong to p1, so they can become a family again; c3 is p2; disabled c4 (p3) and members whose configuration cannot be found are not counted.
        val info = currentModelAllowance(
            RoleChoices(mainGroup = "g1"),
            listOf(config("c1", "p1"), config("c2", "p1"), config("c3", "p2"), config("c4", "p3")),
            listOf(group), providers,
        )
        assertEquals(CurrentModelAllowance("Backup Group", listOf(providers[0], providers[1])), info)
    }

    @Test fun noMainModelHidesTheSection() {
        assertNull(currentModelAllowance(RoleChoices(), emptyList(), emptyList(), providers))
        assertNull(currentModelAllowance(RoleChoices(), listOf(config("c1", "p1")), emptyList(), providers))
    }

    @Test fun staleReferencesFallBackToNothing() {
        // The configuration has been deleted (not in configs) or the service provider no longer exists (prune) does not show, without misleading the old balance
        assertNull(currentModelAllowance(RoleChoices(main = "gone"), emptyList(), emptyList(), providers))
        val info = currentModelAllowance(
            RoleChoices(main = "c1"), listOf(config("c1", "gone-provider")), emptyList(), providers,
        )
        assertNull(info)
        assertNull(currentModelAllowance(RoleChoices(mainGroup = "gone"), emptyList(), emptyList(), providers))
    }

    // ---- Main model selection for this dialog (main model entrance above the input box) ----

    private fun store() = ProviderStore(tmp.root, AesGcmKeyCipher { key })

    /** Connect to a service provider and list its models, without selecting any purpose. */
    private fun connected(s: ProviderStore, name: String, host: String, vararg models: String): Provider =
        s.connect(name, ProviderConfig.Kind.OpenAiCompat, "https://$host.test/v1", "key", models.map { ListedModel(it) })

    /** A service provider that only hangs one model can easily build the model configuration; return (service provider, configuration id). */
    private fun ownModel(s: ProviderStore, name: String, host: String, model: String, tools: Boolean = true): Pair<Provider, String> {
        val p = connected(s, name, host, model)
        return p to s.ensureConfig(p.id, model, caps(tools))!!
    }

    @Test fun conversationOverrideReplacesTheGlobalMainModel() {
        val s = store()
        val global = connected(s, "Global service provider", "global", "m-a")
        assertTrue(s.use(ModelRole.Main, global.id, "m-a", caps()))
        val (own, ownConfig) = ownModel(s, "This interlocutor", "own", "m-b")

        // Follow the global: show the master global model and its service provider as usual
        assertEquals(CurrentModelAllowance("m-a", listOf(global)), currentModelAllowance(s))
        assertEquals(CurrentModelAllowance("m-a", listOf(global)), currentModelAllowance(s, null))
        // This conversation singled out another model: show it and its service provider, the one that doesn't show up
        assertEquals(CurrentModelAllowance("m-b", listOf(own)), currentModelAllowance(s, ModelChoice.Model(ownConfig)))
    }

    @Test fun conversationGroupOverrideShowsTheGroupAndItsProviders() {
        val s = store()
        val global = connected(s, "Global service provider", "global", "m-a")
        assertTrue(s.use(ModelRole.Main, global.id, "m-a", caps()))
        val kimi = connected(s, "Kimi", "kimi", "k1", "k2")
        val deepseek = connected(s, "DeepSeek", "deepseek", "d1")
        val k1 = s.ensureConfig(kimi.id, "k1", caps())!!
        val k2 = s.ensureConfig(kimi.id, "k2", caps())!!
        val d1 = s.ensureConfig(deepseek.id, "d1", caps())!!
        assertTrue(s.saveGroup(ModelGroup("g", "Group of the dialogue", members = listOf(GroupMember(k1), GroupMember(k2), GroupMember(d1)))))

        // Group name + Enable service provider of member to weigh: two members of Kimi count as one
        assertEquals(CurrentModelAllowance("Group of the dialogue", listOf(kimi, deepseek)), currentModelAllowance(s, ModelChoice.Group("g")))
    }

    @Test fun invalidConversationOverrideFallsBackToTheGlobalMainModel() {
        val s = store()
        val global = connected(s, "Global service provider", "global", "m-a")
        assertTrue(s.use(ModelRole.Main, global.id, "m-a", caps()))
        val (_, noTools) = ownModel(s, "Unsupported Tools", "notools", "m-c", tools = false)

        // The configuration to which you're pointing is no longer there.(It's deleted. KeyClear the configuration.)Or the group doesn't exist or the model can't be the main model.:
        // This conversation will actually be using the master global model, and it will also have to be shown on the panel
        val expected = CurrentModelAllowance("m-a", listOf(global))
        assertEquals(expected, currentModelAllowance(s, ModelChoice.Model("gone")))
        assertEquals(expected, currentModelAllowance(s, ModelChoice.Group("gone")))
        assertEquals(expected, currentModelAllowance(s, ModelChoice.Model(noTools)))
    }

    @Test fun conversationOverrideCountsEvenWithoutAGlobalMainModel() {
        val s = store()
        val (own, ownConfig) = ownModel(s, "This interlocutor", "own", "m-b")

        // This area is not originally displayed when the main model is not selected globally; this dialog specifies a usable one, which is the model to be used in this dialog.
        assertNull(currentModelAllowance(s))
        assertEquals(CurrentModelAllowance("m-b", listOf(own)), currentModelAllowance(s, ModelChoice.Model(ownConfig)))
    }
}
