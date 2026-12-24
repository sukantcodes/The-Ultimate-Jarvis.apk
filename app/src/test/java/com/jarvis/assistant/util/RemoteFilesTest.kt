package com.jarvis.assistant.util

import com.jarvis.assistant.ui.chat.DancePlayerDialog
import com.jarvis.assistant.ui.chat.JollyPetView
import com.jarvis.assistant.ui.chat.PetAnimationManager
import com.jarvis.assistant.ui.chat.PetClips
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class RemoteFilesTest {

    private val listed = RemoteFileList.ALL.map { it.path }.toSet()

    private fun assertAvailable(clip: String) =
        assertTrue("$clip is neither bundled nor downloadable", PetClips.isBundled(clip) || PetClips.remotePath(clip) in listed)

    @Test
    fun everyPetClipIsBundledOrDownloadable() {
        for (state in JollyPetView.State.values()) for (colour in PetAnimationManager.PetColour.values()) {
            for (dark in listOf(false, true)) assertAvailable(PetAnimationManager.resFor(state, dark, colour))
        }
        for (hint in listOf(null, "love", "gym", "spooky", "party", "money")) assertAvailable(DancePlayerDialog.clipFor(hint))
    }

    @Test
    fun listMatchesTheFilesInTheRepository() {
        val root = listOf(File("../remote-assets"), File("remote-assets")).first { it.isDirectory }
        for (entry in RemoteFileList.ALL) {
            val file = File(root, entry.path)
            assertEquals(entry.path, entry.size, file.length())
            assertEquals(entry.path, entry.sha256, RemoteFiles.sha256(file))
        }
    }
}
