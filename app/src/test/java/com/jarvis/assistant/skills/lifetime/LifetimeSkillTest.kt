package com.jarvis.assistant.skills.lifetime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LifetimeSkillTest {
    @get:Rule val folder = TemporaryFolder()

    private var owner = "user-1"
    private var now = 1000L
    private fun store() = LifetimeSkillStore(folder.root, owner = { owner }, clock = { now++ })

    @Test fun shelvesAcceptNaturalWords() {
        assertEquals(SkillKind.WEBSITE, SkillKind.fromText("Website generation"))
        assertEquals(SkillKind.DOCUMENT, SkillKind.fromText("pptx"))
        assertEquals(SkillKind.OTHER, SkillKind.fromText("others"))
    }

    @Test fun savedSkillsSurviveReopeningAndUpdatesKeepInstallDate() {
        val s = store()
        val first = s.save(SkillKind.WEBSITE, "Pro Design", "d", "body one", "")
        val again = store().save(SkillKind.WEBSITE, "Pro Design", "d2", "body two", "")
        assertEquals(first.createdAtMs, again.createdAtMs)
        assertEquals(1, store().all().size)
        assertEquals("body two", store().all().first().body)
    }

    @Test fun accountsAreSeparateAndGuestSkillsMoveIntoTheAccount() {
        owner = "guest"
        store().save(SkillKind.DOCUMENT, "Memo Style", "", "memo rules", "")
        owner = "user-2"
        assertTrue(store().all().isEmpty())
        assertEquals(1, store().adoptGuestSkills())
        assertEquals("Memo Style", store().all().first().name)
    }

    @Test fun removalLeavesAMarkerSoSyncCanCarryIt() {
        val s = store()
        val k = s.save(SkillKind.OTHER, "Tone", "", "x", "")
        assertTrue(s.remove(k.id))
        assertTrue(s.all().isEmpty())
        assertEquals(1, s.all(includeDeleted = true).size)
    }

    @Test fun mergeKeepsTheNewerChange() {
        val s = store()
        val mine = s.save(SkillKind.WEBSITE, "A", "", "old", "")
        val newer = mine.copy(body = "cloud", updatedAtMs = mine.updatedAtMs + 50)
        assertEquals(1, s.merge(listOf(newer)).size)
        assertEquals("cloud", s.find("A")?.body)
        assertEquals(0, s.merge(listOf(mine)).size)
    }

    @Test fun detectsWebsiteAndDocumentJobsAndKeepsFollowUps() {
        assertTrue(SkillKind.WEBSITE in LifetimeSkillPrompt.detect("create a landing page for my cafe"))
        assertTrue(SkillKind.DOCUMENT in LifetimeSkillPrompt.detect("make me a pptx about solar"))
        assertTrue(LifetimeSkillPrompt.detect("please invite my friend").isEmpty())
        assertTrue(LifetimeSkillPrompt.detect("what is the weather").isEmpty())
        assertTrue(SkillKind.WEBSITE in LifetimeSkillPrompt.detect("make the header darker", listOf("build me a website for a gym")))
    }

    @Test fun mandatoryBlockHoldsEnabledSkillsOfTheNeededShelfOnly() {
        val web = LifetimeSkill("w", SkillKind.WEBSITE, "Web Pro", "wd", "WEBBODY", "", true, false, 1, 1)
        val doc = LifetimeSkill("d", SkillKind.DOCUMENT, "Doc Pro", "dd", "DOCBODY", "", true, false, 2, 2)
        val off = web.copy(id = "o", name = "Off", body = "OFFBODY", enabled = false)
        val block = LifetimeSkillPrompt.mandatoryBlock(setOf(SkillKind.WEBSITE), listOf(web, doc, off))
        assertTrue(block.contains("WEBBODY"))
        assertFalse(block.contains("DOCBODY"))
        assertFalse(block.contains("OFFBODY"))
        assertEquals("", LifetimeSkillPrompt.mandatoryBlock(emptySet(), listOf(web, doc)))
    }

    @Test fun skillFilesReadWithOrWithoutFrontMatter() {
        val a = LifetimeSkillText.parse("---\nname: ui-pro\ndescription: Great UI\n---\n# Rules\nUse grids.")
        assertEquals("ui-pro", a?.name)
        assertEquals("Great UI", a?.description)
        assertTrue(a!!.body.startsWith("# Rules"))
        val b = LifetimeSkillText.parse("# My Skill\nDo the thing carefully.")
        assertNotNull(b)
        assertEquals("My Skill", b?.name)
    }

    @Test fun githubLinksBecomeRawAddresses() {
        val blob = LifetimeSkills.rawCandidates("https://github.com/acme/skills/blob/main/web/SKILL.md")
        assertEquals(listOf("https://raw.githubusercontent.com/acme/skills/main/web/SKILL.md"), blob)
        assertTrue(LifetimeSkills.rawCandidates("https://github.com/acme/skills").first().endsWith("/main/SKILL.md"))
        assertTrue(LifetimeSkills.rawCandidates("https://evil.example.com/x/SKILL.md").isEmpty())
    }
}
