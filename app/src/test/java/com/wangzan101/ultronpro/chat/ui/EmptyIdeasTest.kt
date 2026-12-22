package com.wangzan101.ultronpro.chat.ui

import com.wangzan101.ultronpro.settings.RecommendedTask
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

class EmptyIdeasTest {
    private fun idea(id: String, scene: String? = null, promo: Boolean = false) =
        Idea(RecommendedTask(id, id, id), UltronProIcons.Spark, scene, if (promo) id else null)

    /** Promotions that have not been clicked are ranked first. When all three are present, they are the only ones. */
    @Test fun promosComeFirst() {
        val promos = listOf(idea("star", promo = true), idea("follow", promo = true), idea("group", promo = true))
        val picked = pickIdeas(promos, listOf(idea("a", "food")), Random(1)) { error("No need for a patch") }
        assertEquals(listOf("star", "follow", "group"), picked.map { it.task.id })
    }

    /** The positions vacated after the promotion point are filled in from the case library, so the scenes are not the same. */
    @Test fun libraryFillsWithDistinctScenes() {
        val library = listOf(idea("f1", "food"), idea("f2", "food"), idea("f3", "food"), idea("g1", "go"), idea("s1", "shop"))
        repeat(20) { seed ->
            val picked = pickIdeas(listOf(idea("star", promo = true)), library, Random(seed)) { emptyList() }
            assertEquals(3, picked.size)
            assertEquals("star", picked.first().task.id)
            val scenes = picked.drop(1).map { it.scene }
            assertEquals(scenes.distinct(), scenes)
        }
    }

    /** None of the apps in the case library are installed, and are filled with examples of system actions. */
    @Test fun fillerCoversMissingApps() {
        val picked = pickIdeas(emptyList(), emptyList(), Random(0)) { listOf(idea("maps"), idea("camera"), idea("sms"), idea("dark")) }
        assertEquals(3, picked.size)
    }

    /** Each set of cases can create three different scenarios, and there is no need to collect gold coins or sign in. */
    @Test fun librarySetsCoverThreeScenes() {
        val root = Json.parseToJsonElement(File("src/main/assets/chat/empty_ideas.json").readText()).jsonObject
        listOf("zh", "intl").forEach { set ->
            val scenes = root.getValue(set).jsonArray.map { it.jsonObject.getValue("scene").jsonPrimitive.content }
            assertTrue("$set scenes are less than three", scenes.distinct().size >= 3)
            assertTrue("$set should not have perk", "perk" !in scenes)
            scenes.forEach { assertTrue("$set scene $it has no icon", sceneIcon(it) != UltronProIcons.Spark) }
        }
    }
}
