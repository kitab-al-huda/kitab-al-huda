package com.alfred.kitabalhuda

import com.alfred.kitabalhuda.network.DialogAction
import com.alfred.kitabalhuda.network.DialogButton
import com.alfred.kitabalhuda.network.DialogConditions
import com.alfred.kitabalhuda.network.DialogConfig
import com.alfred.kitabalhuda.network.DialogDef
import com.alfred.kitabalhuda.utils.DialogManager
import com.google.gson.Gson
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class DialogManagerTest {

    private val fixedDate = LocalDate.of(2026, 5, 15)
    private val manager = DialogManager(
        httpClient = OkHttpClient(),
        clock = { fixedDate }
    )
    private val gson = Gson()

    private fun sampleDialog(
        id: String = "promo_1",
        conditions: DialogConditions? = null,
        icon: String? = null
    ) = DialogDef(
        id = id,
        title = "عنوان الإعلان",
        message = "رسالة الإعلان",
        buttons = listOf(
            DialogButton(
                text = "حسناً",
                style = "filled",
                action = DialogAction(type = "dismiss", value = null)
            )
        ),
        conditions = conditions,
        icon = icon
    )

    // ── shouldShow: conditions ───────────────────────────────────────────

    @Test
    fun shouldShow_returnsTrueWhenConditionsNull() {
        val dialog = sampleDialog(conditions = null)
        assertTrue(manager.shouldShow(dialog, appVersionCode = 5L, wasAlreadyShown = true))
    }

    @Test
    fun shouldShow_enforcesMinVersionCode() {
        val dialog = sampleDialog(conditions = DialogConditions(minVersionCode = 5))
        assertFalse(manager.shouldShow(dialog, appVersionCode = 4L, wasAlreadyShown = false))
        assertTrue(manager.shouldShow(dialog, appVersionCode = 5L, wasAlreadyShown = false))
        assertTrue(manager.shouldShow(dialog, appVersionCode = 6L, wasAlreadyShown = false))
    }

    @Test
    fun shouldShow_enforcesMaxVersionCode() {
        val dialog = sampleDialog(conditions = DialogConditions(maxVersionCode = 5))
        assertTrue(manager.shouldShow(dialog, appVersionCode = 4L, wasAlreadyShown = false))
        assertTrue(manager.shouldShow(dialog, appVersionCode = 5L, wasAlreadyShown = false))
        assertFalse(manager.shouldShow(dialog, appVersionCode = 6L, wasAlreadyShown = false))
    }

    @Test
    fun shouldShow_enforcesVersionRange() {
        val dialog = sampleDialog(conditions = DialogConditions(minVersionCode = 3, maxVersionCode = 5))
        assertFalse(manager.shouldShow(dialog, appVersionCode = 2L, wasAlreadyShown = false))
        assertTrue(manager.shouldShow(dialog, appVersionCode = 3L, wasAlreadyShown = false))
        assertTrue(manager.shouldShow(dialog, appVersionCode = 4L, wasAlreadyShown = false))
        assertTrue(manager.shouldShow(dialog, appVersionCode = 5L, wasAlreadyShown = false))
        assertFalse(manager.shouldShow(dialog, appVersionCode = 6L, wasAlreadyShown = false))
    }

    @Test
    fun shouldShow_enforcesStartAndEndDatesInclusively() {
        val dialog = sampleDialog(
            conditions = DialogConditions(
                startDate = "2026-05-10",
                endDate = "2026-05-20"
            )
        )
        assertFalse(manager.shouldShow(dialog, 5L, false, today = LocalDate.of(2026, 5, 9)))
        assertTrue(manager.shouldShow(dialog, 5L, false, today = LocalDate.of(2026, 5, 10)))
        assertTrue(manager.shouldShow(dialog, 5L, false, today = LocalDate.of(2026, 5, 15)))
        assertTrue(manager.shouldShow(dialog, 5L, false, today = LocalDate.of(2026, 5, 20)))
        assertFalse(manager.shouldShow(dialog, 5L, false, today = LocalDate.of(2026, 5, 21)))
    }

    @Test
    fun shouldShow_usesInjectedClockByDefault() {
        val activeDialog = sampleDialog(
            conditions = DialogConditions(startDate = "2026-05-15", endDate = "2026-05-15")
        )
        val futureDialog = sampleDialog(
            conditions = DialogConditions(startDate = "2026-05-16")
        )
        assertTrue(manager.shouldShow(activeDialog, 5L, false))
        assertFalse(manager.shouldShow(futureDialog, 5L, false))
    }

    @Test
    fun shouldShow_failsClosedOnInvalidDates() {
        val badStart = sampleDialog(conditions = DialogConditions(startDate = "2026-99-99"))
        val badEnd = sampleDialog(conditions = DialogConditions(endDate = "not-a-date"))
        val emptyStart = sampleDialog(conditions = DialogConditions(startDate = ""))

        assertFalse(manager.shouldShow(badStart, 5L, false))
        assertFalse(manager.shouldShow(badEnd, 5L, false))
        assertFalse(manager.shouldShow(emptyStart, 5L, false))
    }

    @Test
    fun shouldShow_enforcesShowOnceFlag() {
        val showOnceDialog = sampleDialog(conditions = DialogConditions(showOnce = true))
        val repeatableDialog = sampleDialog(conditions = DialogConditions(showOnce = false))

        assertTrue(manager.shouldShow(showOnceDialog, 5L, wasAlreadyShown = false))
        assertFalse(manager.shouldShow(showOnceDialog, 5L, wasAlreadyShown = true))
        assertTrue(manager.shouldShow(repeatableDialog, 5L, wasAlreadyShown = true))
    }

    // ── Lifecycle safety & markAsShown ordering ──────────────────────────

    @Test
    fun showIfNeeded_doesNotMarkAsShownWhenShowingIsAborted() = runBlocking {
        val json = gson.toJson(
            DialogConfig(
                dialogs = listOf(
                    sampleDialog(id = "once_1", conditions = DialogConditions(showOnce = true))
                )
            )
        )
        val markedIds = mutableListOf<String>()

        val shown = manager.showIfNeededInternal(
            fetchJson = { json },
            appVersionCode = 5L,
            wasShown = { false },
            markAsShown = { markedIds.add(it) },
            showOnMain = { false } // e.g. isStateSaved / activity finishing
        )

        assertFalse(shown)
        assertTrue("markAsShown must NOT be called when show is aborted", markedIds.isEmpty())
    }

    @Test
    fun showIfNeeded_doesNotMarkAsShownWhenShowThrows() = runBlocking {
        val json = gson.toJson(
            DialogConfig(
                dialogs = listOf(
                    sampleDialog(id = "once_throw", conditions = DialogConditions(showOnce = true))
                )
            )
        )
        val markedIds = mutableListOf<String>()

        val shown = manager.showIfNeededInternal(
            fetchJson = { json },
            appVersionCode = 5L,
            wasShown = { false },
            markAsShown = { markedIds.add(it) },
            showOnMain = { throw IllegalStateException("Can not perform this action after onSaveInstanceState") }
        )

        assertFalse(shown)
        assertTrue("markAsShown must NOT be called when showDialog throws", markedIds.isEmpty())
    }

    @Test
    fun showIfNeeded_marksAsShownOnlyAfterShowSucceeds() = runBlocking {
        val json = gson.toJson(
            DialogConfig(
                dialogs = listOf(
                    sampleDialog(id = "once_ok", conditions = DialogConditions(showOnce = true))
                )
            )
        )
        val events = mutableListOf<String>()

        val shown = manager.showIfNeededInternal(
            fetchJson = { json },
            appVersionCode = 5L,
            wasShown = { false },
            markAsShown = { id -> events.add("mark:$id") },
            showOnMain = { dialog ->
                events.add("show:${dialog.id}")
                true
            }
        )

        assertTrue(shown)
        assertEquals(listOf("show:once_ok", "mark:once_ok"), events)
    }

    @Test
    fun showIfNeeded_doesNotMarkAsShownWhenShowOnceIsFalse() = runBlocking {
        val json = gson.toJson(
            DialogConfig(
                dialogs = listOf(
                    sampleDialog(id = "repeat_1", conditions = DialogConditions(showOnce = false))
                )
            )
        )
        val markedIds = mutableListOf<String>()

        val shown = manager.showIfNeededInternal(
            fetchJson = { json },
            appVersionCode = 5L,
            wasShown = { false },
            markAsShown = { markedIds.add(it) },
            showOnMain = { true }
        )

        assertTrue(shown)
        assertTrue(markedIds.isEmpty())
    }

    @Test
    fun showIfNeeded_skipsIneligibleDialogsAndShowsFirstEligibleOnly() = runBlocking {
        val json = gson.toJson(
            DialogConfig(
                dialogs = listOf(
                    sampleDialog(id = "already_seen", conditions = DialogConditions(showOnce = true)),
                    sampleDialog(id = "eligible_second", conditions = DialogConditions(showOnce = true)),
                    sampleDialog(id = "eligible_third", conditions = DialogConditions(showOnce = true))
                )
            )
        )
        val shownIds = mutableListOf<String>()
        val markedIds = mutableListOf<String>()

        val result = manager.showIfNeededInternal(
            fetchJson = { json },
            appVersionCode = 5L,
            wasShown = { it == "already_seen" },
            markAsShown = { markedIds.add(it) },
            showOnMain = { dialog ->
                shownIds.add(dialog.id)
                true
            }
        )

        assertTrue(result)
        assertEquals(listOf("eligible_second"), shownIds)
        assertEquals(listOf("eligible_second"), markedIds)
    }

    @Test
    fun showIfNeeded_handlesNullOrMalformedJsonSafely() = runBlocking {
        assertFalse(
            manager.showIfNeededInternal(
                fetchJson = { null },
                appVersionCode = 5L,
                wasShown = { false },
                markAsShown = {},
                showOnMain = { true }
            )
        )
        assertFalse(
            manager.showIfNeededInternal(
                fetchJson = { "{not valid json" },
                appVersionCode = 5L,
                wasShown = { false },
                markAsShown = {},
                showOnMain = { true }
            )
        )
    }

    // ── Action parsers & URL validation ──────────────────────────────────

    @Test
    fun parseReciterId_validatesPositiveIntegers() {
        assertEquals(1, DialogManager.parseReciterId("1"))
        assertEquals(42, DialogManager.parseReciterId("  42  "))

        assertNull(DialogManager.parseReciterId(null))
        assertNull(DialogManager.parseReciterId(""))
        assertNull(DialogManager.parseReciterId("   "))
        assertNull(DialogManager.parseReciterId("0"))
        assertNull(DialogManager.parseReciterId("-3"))
        assertNull(DialogManager.parseReciterId("abc"))
        assertNull(DialogManager.parseReciterId("1:2"))
    }

    @Test
    fun parsePlaySurah_validatesReciterIdAndSurahRange() {
        assertEquals(1 to 1, DialogManager.parsePlaySurah("1:1"))
        assertEquals(5 to 114, DialogManager.parsePlaySurah("5:114"))
        assertEquals(12 to 36, DialogManager.parsePlaySurah(" 12 : 36 "))

        assertNull(DialogManager.parsePlaySurah(null))
        assertNull(DialogManager.parsePlaySurah(""))
        assertNull(DialogManager.parsePlaySurah("1"))
        assertNull(DialogManager.parsePlaySurah("0:1"))
        assertNull(DialogManager.parsePlaySurah("-1:1"))
        assertNull(DialogManager.parsePlaySurah("1:0"))
        assertNull(DialogManager.parsePlaySurah("1:115"))
        assertNull(DialogManager.parsePlaySurah("1:-5"))
        assertNull(DialogManager.parsePlaySurah("1:2:3"))
        assertNull(DialogManager.parsePlaySurah("abc:1"))
        assertNull(DialogManager.parsePlaySurah("1:xyz"))
    }

    @Test
    fun isSafeHttpsUrl_allowsOnlyValidHttpsUrls() {
        assertTrue(DialogManager.isSafeHttpsUrl("https://kitab-al-huda.github.io"))
        assertTrue(DialogManager.isSafeHttpsUrl("https://kitab-al-huda.github.io/download?v=2#latest"))
        assertTrue(DialogManager.isSafeHttpsUrl("HTTPS://example.com/path"))
        assertTrue(DialogManager.isSafeHttpsUrl("  https://example.com  "))

        assertFalse(DialogManager.isSafeHttpsUrl("http://kitab-al-huda.github.io"))
        assertFalse(DialogManager.isSafeHttpsUrl("javascript:alert(1)"))
        assertFalse(DialogManager.isSafeHttpsUrl("intent://example.com#Intent;end"))
        assertFalse(DialogManager.isSafeHttpsUrl("file:///etc/passwd"))
        assertFalse(DialogManager.isSafeHttpsUrl("data:text/html,<h1>Hi</h1>"))
        assertFalse(DialogManager.isSafeHttpsUrl("https://"))
        assertFalse(DialogManager.isSafeHttpsUrl("https:///missing-host"))
        assertFalse(DialogManager.isSafeHttpsUrl("https://example.com/with space"))
        assertFalse(DialogManager.isSafeHttpsUrl(null))
        assertFalse(DialogManager.isSafeHttpsUrl(""))
        assertFalse(DialogManager.isSafeHttpsUrl("   "))
    }

    // ── Backwards-compatible Gson parsing ────────────────────────────────

    @Test
    fun gsonParsing_legacyJsonWithoutIconFieldRemainsCompatible() {
        val legacyJson = """
            {
              "dialogs": [
                {
                  "id": "update_v2",
                  "title": "تحديث جديد",
                  "message": "يتوفر إصدار جديد من التطبيق",
                  "imageUrl": null,
                  "buttons": [
                    {
                      "text": "تحديث الآن",
                      "style": "filled",
                      "action": { "type": "open_url", "value": "https://kitab-al-huda.github.io" }
                    },
                    {
                      "text": "لاحقاً",
                      "style": "text",
                      "action": { "type": "dismiss", "value": null }
                    }
                  ],
                  "conditions": {
                    "minVersionCode": 1,
                    "maxVersionCode": 4,
                    "startDate": "2026-01-01",
                    "endDate": "2026-12-31",
                    "showOnce": true
                  }
                }
              ]
            }
        """.trimIndent()

        val config = gson.fromJson(legacyJson, DialogConfig::class.java)
        assertEquals(1, config.dialogs.size)
        val dialog = config.dialogs[0]
        assertEquals("update_v2", dialog.id)
        assertEquals("تحديث جديد", dialog.title)
        assertNull(dialog.icon)
        assertEquals(2, dialog.buttons.size)
        assertEquals("open_url", dialog.buttons[0].action.type)
        assertEquals("https://kitab-al-huda.github.io", dialog.buttons[0].action.value)
        assertEquals(true, dialog.conditions?.showOnce)
    }

    @Test
    fun gsonParsing_newJsonWithIconAndInAppActionsParsesCleanly() {
        val newJson = """
            {
              "dialogs": [
                {
                  "id": "new_reciter_2026",
                  "title": "قارئ جديد متوفر",
                  "message": "تمت إضافة تلاوات جديدة بدون استهلاك الرصيد",
                  "icon": "reciter",
                  "buttons": [
                    {
                      "text": "تصفح السور",
                      "style": "filled",
                      "action": { "type": "open_reciter", "value": "3" }
                    },
                    {
                      "text": "استمع لسورة يس",
                      "style": "outlined",
                      "action": { "type": "play_surah", "value": "3:36" }
                    },
                    {
                      "text": "شارك التطبيق",
                      "style": "text",
                      "action": { "type": "share_app", "value": null }
                    }
                  ],
                  "conditions": {
                    "showOnce": true
                  }
                }
              ]
            }
        """.trimIndent()

        val config = gson.fromJson(newJson, DialogConfig::class.java)
        assertEquals(1, config.dialogs.size)
        val dialog = config.dialogs[0]
        assertEquals("new_reciter_2026", dialog.id)
        assertEquals("reciter", dialog.icon)
        assertEquals(3, dialog.buttons.size)
        assertEquals("open_reciter", dialog.buttons[0].action.type)
        assertEquals("3", dialog.buttons[0].action.value)
        assertEquals("play_surah", dialog.buttons[1].action.type)
        assertEquals("3:36", dialog.buttons[1].action.value)
        assertEquals("share_app", dialog.buttons[2].action.type)
        assertNull(dialog.buttons[2].action.value)
    }
}
