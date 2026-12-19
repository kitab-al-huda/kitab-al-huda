package com.alfred.kitabalhuda

import com.alfred.kitabalhuda.database.entity.ReciteurEntity
import com.alfred.kitabalhuda.ui.quran.extractDistinctRiwayas
import com.alfred.kitabalhuda.ui.quran.filterReciters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReciterFilterTest {

    private val sampleReciters = listOf(
        ReciteurEntity(
            id = 1,
            nom = "مشاري بن راشد العفاسي",
            imageUrl = "",
            description = "إمام المسجد الكبير في الكويت",
            isZeroRated = true,
            riwaya = "حفص عن عاصم"
        ),
        ReciteurEntity(
            id = 5,
            nom = "ماهر المعيقلي",
            imageUrl = "",
            description = "إمام وخطيب المسجد الحرام",
            isZeroRated = true,
            riwaya = "حفص عن عاصم"
        ),
        ReciteurEntity(
            id = 10,
            nom = "عمر القزابري",
            imageUrl = "",
            description = "قارئ مغربي برواية ورش",
            isZeroRated = false,
            riwaya = "ورش عن نافع"
        ),
        ReciteurEntity(
            id = 13,
            nom = "إدريس أبكر",
            imageUrl = "",
            description = "قارئ قرآن كريم",
            isZeroRated = false,
            riwaya = " حفص عن عاصم "
        ),
        ReciteurEntity(
            id = 99,
            nom = "قارئ تجريبي",
            imageUrl = "",
            description = null,
            isZeroRated = false,
            riwaya = "   "
        )
    )

    @Test
    fun extractDistinctRiwayas_trimsDeduplicatesAndSkipsBlank() {
        val riwayas = extractDistinctRiwayas(sampleReciters)
        assertEquals(listOf("حفص عن عاصم", "ورش عن نافع"), riwayas)
    }

    @Test
    fun filterReciters_defaultReturnsAll() {
        val result = filterReciters(
            reciters = sampleReciters,
            query = "",
            zeroRatedOnly = false,
            selectedRiwaya = null
        )
        assertEquals(sampleReciters.size, result.size)
    }

    @Test
    fun filterReciters_zeroRatedOnlyReturnsOnlyZeroRated() {
        val result = filterReciters(
            reciters = sampleReciters,
            query = "",
            zeroRatedOnly = true,
            selectedRiwaya = null
        )
        assertEquals(listOf(1, 5), result.map { it.id })
    }

    @Test
    fun filterReciters_byRiwayaMatchesTrimmedValue() {
        val warsh = filterReciters(
            reciters = sampleReciters,
            query = "",
            zeroRatedOnly = false,
            selectedRiwaya = "ورش عن نافع"
        )
        assertEquals(listOf(10), warsh.map { it.id })

        val hafs = filterReciters(
            reciters = sampleReciters,
            query = "",
            zeroRatedOnly = false,
            selectedRiwaya = "حفص عن عاصم"
        )
        assertEquals(listOf(1, 5, 13), hafs.map { it.id })
    }

    @Test
    fun filterReciters_normalizesArabicAlifAndDiacritics() {
        val idrisWithoutHamza = filterReciters(
            reciters = sampleReciters,
            query = "ادريس ابكر",
            zeroRatedOnly = false,
            selectedRiwaya = null
        )
        assertEquals(listOf(13), idrisWithoutHamza.map { it.id })

        val afasyWithDiacritics = filterReciters(
            reciters = sampleReciters,
            query = "العَفَاسِي",
            zeroRatedOnly = false,
            selectedRiwaya = null
        )
        assertEquals(listOf(1), afasyWithDiacritics.map { it.id })
    }

    @Test
    fun filterReciters_matchesRiwayaAndDescriptionInQuery() {
        val byRiwayaQuery = filterReciters(
            reciters = sampleReciters,
            query = "ورش",
            zeroRatedOnly = false,
            selectedRiwaya = null
        )
        assertEquals(listOf(10), byRiwayaQuery.map { it.id })

        val byDescriptionQuery = filterReciters(
            reciters = sampleReciters,
            query = "الكويت",
            zeroRatedOnly = false,
            selectedRiwaya = null
        )
        assertEquals(listOf(1), byDescriptionQuery.map { it.id })
    }

    @Test
    fun filterReciters_combinesZeroRatedAndRiwayaAndQuery() {
        val none = filterReciters(
            reciters = sampleReciters,
            query = "",
            zeroRatedOnly = true,
            selectedRiwaya = "ورش عن نافع"
        )
        assertTrue(none.isEmpty())

        val maher = filterReciters(
            reciters = sampleReciters,
            query = "الحرام",
            zeroRatedOnly = true,
            selectedRiwaya = "حفص عن عاصم"
        )
        assertEquals(listOf(5), maher.map { it.id })
    }
}
