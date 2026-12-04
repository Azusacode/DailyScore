package com.dailyscore.app.location

import com.dailyscore.app.data.SavedPlaceEntity
import com.dailyscore.app.model.LocationMatch
import com.dailyscore.app.model.PlaceKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaceMatchTest {
    @Test
    fun `any and outdoor do not require location check`() {
        assertFalse(PlaceKind.Any.needsCheck)
        assertFalse(PlaceKind.Outdoor.needsCheck)
        assertEquals(LocationMatch.NotRequired, LocationService.match(null, PlaceKind.Any, emptyList()))
        assertEquals(LocationMatch.NotRequired, LocationService.match(null, PlaceKind.Outdoor, emptyList()))
    }

    @Test
    fun `school and home without saved coords return unknown`() {
        assertEquals(LocationMatch.Unknown, LocationService.match(null, PlaceKind.School, emptyList()))
        assertEquals(LocationMatch.Unknown, LocationService.match(null, PlaceKind.Home, emptyList()))
    }

    @Test
    fun `new places without saved coords return notRequired`() {
        for (kind in listOf(PlaceKind.Office, PlaceKind.Library, PlaceKind.Cafe, PlaceKind.Gym)) {
            assertTrue(kind.needsCheck)
            assertEquals(LocationMatch.NotRequired, LocationService.match(null, kind, emptyList()))
        }
    }

    @Test
    fun `new place with saved coords but null location returns unknown`() {
        val saved = listOf(SavedPlaceEntity(PlaceKind.Cafe.raw, "咖啡馆", 35.68, 139.76, 150.0))
        assertEquals(LocationMatch.Unknown, LocationService.match(null, PlaceKind.Cafe, saved))
    }

    @Test
    fun `savable places list has 6 items and old raw strings are preserved`() {
        assertEquals(6, PlaceKind.savable.size)
        assertEquals(PlaceKind.School, PlaceKind.of("school"))
        assertEquals(PlaceKind.Home, PlaceKind.of("home"))
        assertEquals(PlaceKind.Any, PlaceKind.of("any"))
        assertEquals(PlaceKind.Office, PlaceKind.of("office"))
        assertEquals(PlaceKind.Library, PlaceKind.of("library"))
        assertEquals(PlaceKind.Cafe, PlaceKind.of("cafe"))
        assertEquals(PlaceKind.Gym, PlaceKind.of("gym"))
        assertEquals(PlaceKind.Outdoor, PlaceKind.of("outdoor"))
    }
}
