package com.example.jarvix.domain.intent

import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class DefaultIntentClassifierTest {

    private lateinit var classifier: DefaultIntentClassifier

    @Before
    fun setUp() {
        classifier = DefaultIntentClassifier()
    }

    @Test
    fun testClassify_greetings_returnsConversation() = runTest {
        val greetings = listOf(
            "hello",
            "hi",
            "hey",
            "good morning",
            "good evening",
            "greetings"
        )
        for (greeting in greetings) {
            val intent = classifier.classify(greeting)
            assertTrue("Expected Conversation intent for '$greeting'", intent is UserIntent.Conversation)
            val conversation = intent as UserIntent.Conversation
            assertNotNull("Response should not be null for '$greeting'", conversation.response)
        }
    }

    @Test
    fun testClassify_identityQueries_returnsConversation() = runTest {
        val identityQueries = listOf(
            "who are you?",
            "what is your name?",
            "what can you do?",
            "who created you?"
        )
        for (query in identityQueries) {
            val intent = classifier.classify(query)
            assertTrue("Expected Conversation intent for '$query'", intent is UserIntent.Conversation)
            val conversation = intent as UserIntent.Conversation
            assertNotNull("Response should not be null for '$query'", conversation.response)
        }
    }

    @Test
    fun testClassify_scienceQuestions_returnsConversation() = runTest {
        val scienceQuestions = listOf(
            "what is gravity?",
            "why is the sky blue?",
            "how far is the moon?",
            "explain photosynthesis",
            "what is the speed of light?",
            "how do black holes work?",
            "why do planets orbit the sun?"
        )
        for (question in scienceQuestions) {
            val intent = classifier.classify(question)
            assertTrue("Expected Conversation intent for '$question'", intent is UserIntent.Conversation)
            val conversation = intent as UserIntent.Conversation
            assertNotNull("Response should not be null for '$question'", conversation.response)
        }
    }

    @Test
    fun testClassify_generalQuestionsAndQA_returnsConversation() = runTest {
        val generalQueries = listOf(
            "tell me a joke",
            "what is 2 + 2?",
            "how are you",
            "thank you",
            "thanks",
            "describe quantum physics"
        )
        for (query in generalQueries) {
            val intent = classifier.classify(query)
            assertTrue("Expected Conversation intent for '$query'", intent is UserIntent.Conversation)
        }
    }

    @Test
    fun testClassify_deviceCommands_returnsDeviceTask() = runTest {
        val deviceTasks = listOf(
            "open settings",
            "open com.example.app",
            "launch camera",
            "tap Settings",
            "tap submit",
            "click login",
            "scroll down",
            "press back",
            "go back",
            "type hello in search",
            "long press item"
        )
        for (task in deviceTasks) {
            val intent = classifier.classify(task)
            assertTrue("Expected DeviceTask intent for '$task'", intent is UserIntent.DeviceTask)
        }
    }

    @Test
    fun testClassify_emptyInput_returnsNeedsClarification() = runTest {
        val emptyIntent = classifier.classify("   ")
        assertTrue(emptyIntent is UserIntent.NeedsClarification)
        val clarification = emptyIntent as UserIntent.NeedsClarification
        assertTrue(clarification.reason.contains("empty"))
    }

    @Test
    fun testClassify_p0RegressionMatrix() = runTest {
        // INT-001: Bengali support question -> Conversation
        val int001 = classifier.classify("does this voice recognizer support Bengali")
        assertTrue(int001 is UserIntent.Conversation)

        // INT-003: Bengali help / capability questions -> Conversation
        assertTrue(classifier.classify("বাংলায় আমাকে সাহায্য করো") is UserIntent.Conversation)
        assertTrue(classifier.classify("বাংলায় তুমি কী কী করতে পারো?") is UserIntent.Conversation)

        // INT-004: Bengali device command -> DeviceTask
        assertTrue(classifier.classify("সেটিংস খোলো") is UserIntent.DeviceTask)

        // INT-006: Question containing 'back' -> Conversation
        assertTrue(classifier.classify("what does back mean?") is UserIntent.Conversation)

        // INT-007: Negated command -> NeedsClarification (never DeviceTask)
        assertTrue(classifier.classify("don't go back") is UserIntent.NeedsClarification)
        assertTrue(classifier.classify("do not open settings") is UserIntent.NeedsClarification)
    }
}

