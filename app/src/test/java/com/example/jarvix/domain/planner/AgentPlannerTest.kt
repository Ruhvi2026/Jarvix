package com.example.jarvix.domain.planner

import com.example.jarvix.device.app.InstalledAppEntry
import com.example.jarvix.device.app.PackageManagerAppResolver
import com.example.jarvix.domain.autonomy.RiskLevel
import com.example.jarvix.domain.model.UIAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentPlannerTest {

    private val planner = DefaultAgentPlanner()
    private val resolver = PackageManagerAppResolver(
        installedAppsOverride = listOf(
            InstalledAppEntry("com.google.android.youtube", "YouTube", "youtube"),
            InstalledAppEntry("com.android.camera", "Camera", "camera"),
            InstalledAppEntry("com.android.settings", "Settings", "settings"),
            InstalledAppEntry("com.grofers.customerapp", "Blinkit: Grocery in 10 min", "blinkit: grocery in 10 min")
        )
    )

    @Test
    fun compoundPlan_openYouTubeAndPlaySong_createsMultiStepWorkflow() {
        val plan = planner.createPlan("Open YouTube and play Kesariya", appResolver = resolver)
        assertTrue(plan.isExecutable)
        assertEquals(4, plan.steps.size)
        assertTrue(plan.steps[0].action is UIAction.LaunchTarget)
        assertEquals("com.google.android.youtube", (plan.steps[0].action as UIAction.LaunchTarget).packageName)
        assertEquals(StepTargetHint.YOUTUBE_SEARCH_BUTTON, plan.steps[1].targetHint)
        assertTrue(plan.steps[2].action is UIAction.InputText)
        assertEquals("Kesariya", (plan.steps[2].action as UIAction.InputText).text)
        assertTrue((plan.steps[2].action as UIAction.InputText).submit)
        assertEquals(StepTargetHint.FIRST_VIDEO_RESULT, plan.steps[3].targetHint)
    }

    @Test
    fun compoundPlan_bengaliOpenYouTubeAndPlaySong_createsMultiStepWorkflow() {
        val plan = planner.createPlan("ইউটিউব খুলে একটা গান চালাও", appResolver = resolver)
        assertTrue(plan.isExecutable)
        assertEquals(4, plan.steps.size)
        assertEquals("com.google.android.youtube", (plan.steps[0].action as UIAction.LaunchTarget).packageName)
        assertEquals("trending songs", (plan.steps[2].action as UIAction.InputText).text)
    }

    @Test
    fun compoundPlan_openCameraAndClickPhoto_createsMultiStepWorkflow() {
        val plan = planner.createPlan("Open Camera and click a photo", appResolver = resolver)
        assertTrue(plan.isExecutable)
        assertEquals(3, plan.steps.size)
        assertEquals("com.android.camera", (plan.steps[0].action as UIAction.LaunchTarget).packageName)
        assertTrue(plan.steps[1].isOptional)
        assertEquals(StepTargetHint.CAMERA_SHUTTER_BUTTON, plan.steps[2].targetHint)
    }

    @Test
    fun compoundPlan_openCameraAndRecordVideo_createsMultiStepWorkflow() {
        val plan = planner.createPlan("Open Camera and record video", appResolver = resolver)
        assertTrue(plan.isExecutable)
        assertEquals(3, plan.steps.size)
        assertEquals(StepTargetHint.CAMERA_VIDEO_MODE, plan.steps[1].targetHint)
        assertEquals(StepTargetHint.CAMERA_RECORD_BUTTON, plan.steps[2].targetHint)
    }

    @Test
    fun orderingAndPayload_typeScrollInSearch_doesNotScrollOrSplit() {
        val plan = planner.createPlan("type scroll in search")
        assertTrue(plan.isExecutable)
        assertEquals(1, plan.steps.size)
        val input = plan.steps[0].action as UIAction.InputText
        assertEquals("scroll", input.text)
        assertEquals("search", input.target.text)

        val splitPlan = planner.createPlan("type hello and world")
        assertTrue(splitPlan.isExecutable)
        assertEquals(1, splitPlan.steps.size)
        assertEquals("hello and world", (splitPlan.steps[0].action as UIAction.InputText).text)
    }

    @Test
    fun bengaliTapSuffix_andDangerousActions_areHandledSafely() {
        val tapPlan = planner.createPlan("সেটিংস ট্যাপ করো")
        assertTrue(tapPlan.isExecutable)
        assertEquals("সেটিংস", (tapPlan.steps[0].action as UIAction.Tap).target.text)

        val dangerPlan = planner.createPlan("tap transfer money")
        assertTrue(dangerPlan.isExecutable)
        assertEquals(RiskLevel.CRITICAL, dangerPlan.steps[0].riskLevel)
        assertTrue(dangerPlan.steps[0].requiresUserApproval)

        val negatedPlan = planner.createPlan("don't open settings")
        assertFalse(negatedPlan.isExecutable)
    }

    @Test
    fun compoundPlan_openYouTubeAndSearchHindiSong_creates3StepWorkflow() {
        val plan = planner.createPlan("open YouTube and search a Hindi song", appResolver = resolver)
        assertTrue(plan.isExecutable)
        assertEquals(3, plan.steps.size)
        assertEquals("com.google.android.youtube", (plan.steps[0].action as UIAction.LaunchTarget).packageName)
        assertEquals(StepTargetHint.YOUTUBE_SEARCH_BUTTON, plan.steps[1].targetHint)
        val input = plan.steps[2].action as UIAction.InputText
        assertEquals("Hindi song", input.text)
        assertTrue(input.submit)
    }

    @Test
    fun dualSearchRule_plainSearchUsesInApp_namedAppSearchesInApp() {
        val plainPlan = planner.createPlan("search Nehru's birthday", appResolver = resolver)
        assertTrue(plainPlan.isExecutable)
        assertEquals(1, plainPlan.steps.size)
        assertEquals("Nehru's birthday", (plainPlan.steps[0].action as UIAction.InAppWebSearch).query)

        val chatGptPlan = planner.createPlan("search quantum computing on ChatGPT", appResolver = resolver)
        assertTrue(chatGptPlan.isExecutable)
        val cgAction = chatGptPlan.steps[0].action as UIAction.SearchInApp
        assertEquals("ChatGPT", cgAction.appNameOrPackage)
        assertEquals("quantum computing", cgAction.query)

        val chromePlan = planner.createPlan("search cats on Chrome", appResolver = resolver)
        assertTrue(chromePlan.isExecutable)
        val chAction = chromePlan.steps[0].action as UIAction.SearchInApp
        assertEquals("Chrome", chAction.appNameOrPackage)
        assertEquals("cats", chAction.query)
    }

    @Test
    fun universalAssistantActions_callScreenshotFlashlightAlarmWhatsApp() {
        val callPlan = planner.createPlan("call Shreya jio", appResolver = resolver)
        assertTrue(callPlan.isExecutable)
        val call = callPlan.steps[0].action as UIAction.PlaceCall
        assertEquals("Shreya", call.contactOrNumber)
        assertEquals("jio", call.simHint)

        val shotPlan = planner.createPlan("take a screenshot", appResolver = resolver)
        assertTrue(shotPlan.isExecutable)
        assertTrue(shotPlan.steps[0].action is UIAction.TakeScreenshot)

        val flashPlan = planner.createPlan("turn on flashlight", appResolver = resolver)
        assertTrue(flashPlan.isExecutable)
        assertTrue((flashPlan.steps[0].action as UIAction.ToggleFlashlight).enabled)

        val alarmPlan = planner.createPlan("set alarm for 7:30 am", appResolver = resolver)
        assertTrue(alarmPlan.isExecutable)
        val alarm = alarmPlan.steps[0].action as UIAction.SetAlarm
        assertEquals(7, alarm.hour)
        assertEquals(30, alarm.minute)

        val waPlan = planner.createPlan("send whatsapp to mom saying hello", appResolver = resolver)
        assertTrue(waPlan.isExecutable)
        val wa = waPlan.steps[0].action as UIAction.SendWhatsAppMessage
        assertEquals("mom", wa.contact)
        assertEquals("hello", wa.message)
        assertTrue(waPlan.steps[0].requiresUserApproval)
    }

    @Test
    fun sttNormalization_screenShotAndBlinkItSearchAndVoipCalls() {
        val shotPlan = planner.createPlan("take a screen shot", appResolver = resolver)
        assertTrue(shotPlan.isExecutable)
        assertTrue(shotPlan.steps[0].action is UIAction.TakeScreenshot)

        val blinkitPlan = planner.createPlan("open blink it and search apple", appResolver = resolver)
        assertTrue(blinkitPlan.isExecutable)
        assertEquals(3, blinkitPlan.steps.size)
        assertEquals("com.grofers.customerapp", (blinkitPlan.steps[0].action as UIAction.LaunchTarget).packageName)
        assertEquals(StepTargetHint.GENERIC_SEARCH_BUTTON, blinkitPlan.steps[1].targetHint)
        val input = blinkitPlan.steps[2].action as UIAction.InputText
        assertEquals("apple", input.text)
        assertTrue(input.submit)

        val waCall = planner.createPlan("call baba on whats app", appResolver = resolver)
        assertTrue(waCall.isExecutable)
        val waAction = waCall.steps[0].action as UIAction.PlaceCall
        assertEquals("baba", waAction.contactOrNumber)
        assertEquals("whatsapp", waAction.callApp)
        assertFalse(waAction.isVideoCall)

        val tgVideo = planner.createPlan("video call mom on telegram", appResolver = resolver)
        assertTrue(tgVideo.isExecutable)
        val tgAction = tgVideo.steps[0].action as UIAction.PlaceCall
        assertEquals("mom", tgAction.contactOrNumber)
        assertEquals("telegram", tgAction.callApp)
        assertTrue(tgAction.isVideoCall)

        val fillerPlan = planner.createPlan("okay you do a thing open blink it and search for apples", appResolver = resolver)
        assertTrue(fillerPlan.isExecutable)
        assertEquals(3, fillerPlan.steps.size)
        assertEquals("com.grofers.customerapp", (fillerPlan.steps[0].action as UIAction.LaunchTarget).packageName)
        assertEquals("apples", (fillerPlan.steps[2].action as UIAction.InputText).text)
    }
}
