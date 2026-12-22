package com.wangzan101.ultronpro.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import com.wangzan101.ultronpro.core.prompt.PersonaStyle
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PersonaStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun store(dir: File = tmp.root) = PersonaStore(dir)

    @Test fun addPersistsAcrossInstances() {
        val dir = tmp.newFolder("p")
        val a = store(dir)
        val p = a.add("Writing Assistant", "Outlines", "First, conclusions, then expansion.").getOrThrow()
        assertEquals(listOf(p), a.personas.value)
        assertEquals(listOf(p), store(dir).personas.value)
        assertTrue(File(dir, "personas.json").readText().contains("\"version\": 1"))
    }

    @Test fun updateBumpsRevisionAndKeepsCreatedAt() {
        val dir = tmp.newFolder("p")
        val s = store(dir)
        val p = s.add("P", "", "a").getOrThrow()
        val next = s.update(p.copy(name = "Q", prompt = "b")).getOrThrow()
        assertEquals(p.createdAt, next.createdAt)
        assertEquals(p.revision + 1, next.revision)
        assertEquals("Q", store(dir).get(p.id)?.name)
    }

    @Test fun duplicateGetsNewIdAndRevision() {
        val dir = tmp.newFolder("p")
        val s = store(dir)
        val p = s.add("P", "", "a").getOrThrow()
        val copy = s.duplicate(p.id).getOrThrow()
        assertNotEquals(p.id, copy.id)
        assertEquals(1, copy.revision)
        assertFalse(copy.builtin)
        assertEquals(2, store(dir).personas.value.size)
    }

    /** Options are saved with the personality, even when copied and renamed; personalities with only options and no instructions can also be saved. */
    @Test fun styleIsStoredAndCarriedByUpdateAndDuplicate() {
        val dir = tmp.newFolder("p")
        val s = store(dir)
        val style = PersonaStyle(base = PersonaStyle.Base.Crisp, emoji = PersonaStyle.Level.Less)
        val p = s.add("- I'm good", "", "", style).getOrThrow()
        assertEquals(style, store(dir).get(p.id)?.style)
        assertTrue(File(dir, "personas.json").readText().contains("\"base\": \"crisp\""))
        val renamed = s.update(p.copy(name = "More capable")).getOrThrow()
        assertEquals(style, renamed.style)
        val changed = s.update(renamed.copy(style = style.copy(length = PersonaStyle.Level.Less))).getOrThrow()
        assertEquals(PersonaStyle.Level.Less, store(dir).get(p.id)?.style?.length)
        assertEquals(changed.style, s.duplicate(p.id).getOrThrow().style)
    }

    /** The file saved before adding the option does not have style: and is read as usual, and the options are all default. */
    @Test fun filesWrittenBeforeOptionsStillLoad() {
        val dir = tmp.newFolder("p")
        File(dir, "personas.json").writeText(
            """{"version":1,"personas":[{"id":"old-1","name":"Writing Assistant","description":"","prompt":"Give a conclusion first. ","revision":3,"createdAt":1,"updatedAt":2,"builtin":false}]}""",
        )
        val p = store(dir).get("old-1")!!
        assertEquals("First, conclusions.", p.prompt)
        assertEquals(3, p.revision)
        assertTrue(p.style.isDefault)
    }

    /** Unknown option values ​​(future versions, manually modified files) are read by default; the file is not renamed to .bad, and other personalities are still there. */
    @Test fun unknownOptionValuesLoadAsDefaultInsteadOfInvalidatingTheFile() {
        val dir = tmp.newFolder("p")
        File(dir, "personas.json").writeText(
            """{"version":1,"personas":[
              {"id":"a","name":"A","prompt":"x","style":{"base":"sarcastic","emoji":"more","length":"huge","future":true}},
              {"id":"b","name":"B","prompt":"y","style":{"base":"warm"}}]}""",
        )
        val s = store(dir)
        assertEquals(PersonaStyle(emoji = PersonaStyle.Level.More), s.get("a")?.style)
        assertEquals(PersonaStyle(base = PersonaStyle.Base.Warm), s.get("b")?.style)
        assertEquals(listOf("personas.json"), dir.list()!!.toList())
    }

    /** The currently used set selected in the settings: remember, you can only point to the ones in the list, delete it and return to the ones that are not in use. */
    @Test fun activePersonaPersistsAndClearsWhenDeleted() {
        val dir = tmp.newFolder("p")
        val s = store(dir)
        assertNull(s.activeId.value)
        assertNull(s.active())
        val a = s.add("A", "", "a").getOrThrow()
        val b = s.add("B", "", "b").getOrThrow()
        assertNull("adding does not select", s.activeId.value)
        assertFalse(s.setActive("missing"))
        assertTrue(s.setActive(a.id))
        assertEquals(a, s.active())
        assertEquals(a.id, store(dir).activeId.value)
        // The change is not working; the change is the one that's in use
        val renamed = s.update(a.copy(name = "A2")).getOrThrow()
        assertEquals(renamed, store(dir).active())
        // Deletes are not affected; deletes are in use and removed from the same disk
        assertTrue(s.delete(b.id))
        assertEquals(a.id, s.activeId.value)
        assertTrue(s.delete(a.id))
        assertNull(s.activeId.value)
        assertNull(store(dir).activeId.value)
        assertTrue(s.setActive(null))
    }

    /** The old file is not active; in the manually modified file, active points to a non-existent personality: it is treated as if it is not in use, and the file is read as usual. */
    @Test fun missingOrDanglingActiveMeansNothingInUse() {
        val old = tmp.newFolder("old")
        File(old, "personas.json").writeText("""{"version":1,"personas":[{"id":"a","name":"A","prompt":"x"}]}""")
        assertNull(store(old).activeId.value)
        assertEquals("A", store(old).get("a")?.name)
        val dangling = tmp.newFolder("dangling")
        File(dangling, "personas.json").writeText("""{"version":1,"active":"gone","personas":[{"id":"a","name":"A","prompt":"x"}]}""")
        assertNull(store(dangling).activeId.value)
        assertEquals(listOf("personas.json"), dangling.list()!!.toList())
    }

    /** Directly change the personality page to the one in use: before the first change, create a set and set it as in use; after the change, it means that it will not be built by default. */
    @Test fun editActiveCreatesOnTheFirstRealChangeThenUpdatesInPlace() {
        val dir = tmp.newFolder("p")
        val s = store(dir)
        // I'm gonna order the "default" that I've chosen: nothing
        s.editActive("My style") { it.copy(style = it.style.copy(base = PersonaStyle.Base.Default)) }.getOrThrow()
        assertTrue(s.personas.value.isEmpty())
        assertNull(s.activeId.value)
        assertFalse(File(dir, "personas.json").exists())

        val first = s.editActive("My style") { it.copy(style = it.style.copy(base = PersonaStyle.Base.Crisp)) }.getOrThrow()
        assertEquals("My style", first.name)
        assertEquals(first.id, store(dir).activeId.value)
        assertEquals(1, first.revision)

        val second = s.editActive("It's not gonna be used") { it.copy(style = it.style.copy(emoji = PersonaStyle.Level.Less)) }.getOrThrow()
        assertEquals(first.id, second.id)
        assertEquals("My style", second.name)
        assertEquals(2, second.revision)
        assertEquals(PersonaStyle(base = PersonaStyle.Base.Crisp, emoji = PersonaStyle.Level.Less), store(dir).active()?.style)
        assertEquals(1, s.personas.value.size)

        // One more slot that has been selected: no writing, no amendment
        val same = s.editActive("It's not gonna be used") { it.copy(style = it.style.copy(emoji = PersonaStyle.Level.Less)) }.getOrThrow()
        assertEquals(2, same.revision)
        assertEquals(second.updatedAt, same.updatedAt)
    }

    /** There are several sets saved but not in use (this is the case after upgrading from the old version bound by dialogue): create a new set and select it after the first change, and the original one will not be left unchanged. */
    @Test fun editActiveWithSavedPersonasButNoneInUseAddsANewOneAndLeavesTheRestAlone() {
        val dir = tmp.newFolder("p")
        val s = store(dir)
        val old = s.add("Crisp", "", "", PersonaStyle(base = PersonaStyle.Base.Crisp)).getOrThrow()
        assertNull(s.activeId.value)
        val created = s.editActive("My style") { it.copy(style = it.style.copy(base = PersonaStyle.Base.Playful)) }.getOrThrow()
        assertNotEquals(old.id, created.id)
        assertEquals("My style", created.name)
        assertEquals(created.id, store(dir).activeId.value)
        assertEquals(old, store(dir).get(old.id))
        assertEquals(2, s.personas.value.size)
    }

    /** The title is saved with the personality; just changing the title is considered a real change (you can create a set and use it); titles with symbols or too long cannot be saved. */
    @Test fun nicknameIsStoredAndValidated() {
        val dir = tmp.newFolder("p")
        val s = store(dir)
        val p = s.editActive("My style") { it.copy(nickname = "Kaguya") }.getOrThrow()
        assertEquals("Kaguya", store(dir).active()?.nickname)
        assertEquals("Kaguya", p.assistant)
        assertFalse(p.changesNothing)
        assertTrue(s.editActive("x") { it.copy(nickname = "Kaguya!") }.isFailure)
        assertTrue(s.editActive("x") { it.copy(nickname = "Word".repeat(17)) }.isFailure)
        assertEquals("Kaguya", s.active()?.nickname)
        // Emptying is the default, ULTRON-PRO; this is all the default, and nothing is changed
        val cleared = s.editActive("x") { it.copy(nickname = "") }.getOrThrow()
        assertEquals("ULTRON-PRO", cleared.assistant)
        assertTrue(cleared.changesNothing)
    }

    /** The title is ULTRON-PRO, and everything else is the default: no change, no construction. Old file does not have nickname: Press ULTRON-PRO. */
    @Test fun defaultNicknameChangesNothing() {
        val dir = tmp.newFolder("p")
        val s = store(dir)
        s.editActive("My style") { it.copy(nickname = " ULTRON-PRO ") }.getOrThrow()
        assertTrue(s.personas.value.isEmpty())
        File(dir, "personas.json").writeText("""{"version":1,"personas":[{"id":"a","name":"A","prompt":"x"}]}""")
        assertEquals("ULTRON-PRO", store(dir).get("a")?.assistant)
    }

    /** The newly created set is in use directly; renaming only changes the name; the copied name is given by the interface and is not in use. */
    @Test fun createRenameAndDuplicate() {
        val dir = tmp.newFolder("p")
        val s = store(dir)
        val a = s.create(" Work ").getOrThrow()
        assertEquals("Work", a.name)
        assertEquals(a.id, s.activeId.value)
        assertTrue(a.style.isDefault)
        val renamed = s.rename(a.id, "Work").getOrThrow()
        assertEquals("Work", store(dir).get(a.id)?.name)
        assertEquals(a.id, s.activeId.value)
        assertTrue(s.rename(a.id, "  ").isFailure)
        assertTrue(s.rename(a.id, "x".repeat(41)).isFailure)
        assertEquals("Work", s.get(a.id)?.name)
        val copy = s.duplicate(a.id) { "$it copy" }.getOrThrow()
        assertEquals("- Work. - Copy", copy.name)
        assertEquals(renamed.id, s.activeId.value)
        val long = s.create("y".repeat(40)).getOrThrow()
        assertEquals(40, s.duplicate(long.id) { "$it copy" }.getOrThrow().name.length)
    }

    /** Up to 20 sets: When the upper limit is reached, new creation, copying, and first modification will not be added. */
    @Test fun thereIsAnUpperLimitOnHowManyAreKept() {
        val s = store(tmp.newFolder("p"))
        repeat(PersonaStore.MAX_PERSONAS) { assertTrue(s.add("P$it", "", "x").isSuccess) }
        assertTrue(s.add("more", "", "x").isFailure)
        assertTrue(s.create("more").isFailure)
        assertTrue(s.duplicate(s.personas.value.first().id).isFailure)
        assertTrue(s.editActive("My style") { it.copy(prompt = "Shorter") }.isFailure)
        assertEquals(PersonaStore.MAX_PERSONAS, s.personas.value.size)
    }

    @Test fun deleteRemovesOnlyThatPersona() {
        val dir = tmp.newFolder("p")
        val s = store(dir)
        val a = s.add("A", "", "a").getOrThrow()
        val b = s.add("B", "", "b").getOrThrow()
        assertTrue(s.delete(a.id))
        assertNull(s.get(a.id))
        assertEquals(listOf(b), store(dir).personas.value)
        assertFalse(s.delete("missing"))
    }

    @Test fun invalidInputIsRejected() {
        val dir = tmp.newFolder("p")
        val s = store(dir)
        assertTrue(s.add("", "", "a").isFailure)
        assertTrue(s.add("x".repeat(PersonaPromptLimit.NAME + 1), "", "a").isFailure)
        assertTrue(s.add("P", "x".repeat(PersonaStore.MAX_DESCRIPTION + 1), "a").isFailure)
        assertTrue(s.add("P", "", "x".repeat(PersonaPromptLimit.CHARS + 1)).isFailure)
        assertTrue(s.personas.value.isEmpty())
    }

    @Test fun corruptFileIsSetAside() {
        val dir = tmp.newFolder("p")
        File(dir, "personas.json").writeText("{not json")
        val s = store(dir)
        assertTrue(s.personas.value.isEmpty())
        assertTrue(dir.listFiles().orEmpty().any { it.name.startsWith("personas.json.bad-") })
    }

    @Test fun emptyPromptIsAllowed() {
        val dir = tmp.newFolder("p")
        val p = store(dir).add("P", "", "").getOrThrow()
        assertEquals("", p.prompt)
    }

    @Test fun idsAreValidated() {
        assertTrue(PersonaStore.isValidId("abc-123_X"))
        assertFalse(PersonaStore.isValidId("../escape"))
        assertFalse(PersonaStore.isValidId(""))
        assertFalse(PersonaStore.isValidId(null))
    }

    /** The upper limit used in the test matches the constant of PersonaPrompt; only change this when renaming. */
    private object PersonaPromptLimit {
        const val NAME = com.wangzan101.ultronpro.core.prompt.PersonaPrompt.MAX_NAME
        const val CHARS = com.wangzan101.ultronpro.core.prompt.PersonaPrompt.MAX_PROMPT_CHARS
    }
}
