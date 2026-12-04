package com.jarvis.assistant.provider

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CreateIntentTest {
    @Test fun detectsCreateRequests() {
        assertTrue(CreateIntent.isCreateRequest("Create a website for my bakery"))
        assertTrue(CreateIntent.isCreateRequest("ek game banao"))
        assertTrue(CreateIntent.isCreateRequest("make a powerpoint presentation about solar energy"))
        assertFalse(CreateIntent.isCreateRequest("how do I make an app"))
        assertFalse(CreateIntent.isCreateRequest("what is the weather"))
    }
}
