package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.ui.more.equipmentFaceUrl
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FriendFaceTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun bothServersResolveHorizontalFacesAndReopenFromCache() = runBlocking {
        val directory = folder.newFolder()
        val atlas = "https://static.atlasacademy.io"
        val names = GameNames(directory, { url ->
            when {
                "/KR/basic_equip" in url -> """[{"id":11,"name":"KR","face":"$atlas/KR/Faces/f_110.png"}]"""
                "/JP/basic_equip" in url -> """[{"id":22,"name":"JP","face":"$atlas/JP/Faces/f_220.png"}]"""
                else -> """[{"id":1,"name":"S","face":"$atlas/KR/Faces/f_10.png"}]"""
            }
        }) { 1000 }.friends(setOf(1), setOf(11, 22), hasJpAccount = true)
        assertEquals("$atlas/KR/Faces/f_10.png", names.servantData[1]?.icon)
        assertEquals("$atlas/KR/EquipFaces/f_110.png", equipmentFaceUrl(names.equipData[11]?.icon))
        assertEquals("$atlas/JP/EquipFaces/f_220.png", equipmentFaceUrl(names.equipData[22]?.icon))
        val offline = GameNames(directory, {
            error("offline")
        }) { 1001 }.friends(setOf(1), setOf(11, 22), hasJpAccount = true)
        assertEquals(names.equipData, offline.equipData)
    }

    @Test fun rejectIllustrationsAndUntrustedFaces() {
        val root = "https://static.atlasacademy.io/JP"
        assertEquals("$root/EquipFaces/f_110.png", equipmentFaceUrl("$root/EquipFaces/f_110.png"))
        assertNull(equipmentFaceUrl(null))
        assertNull(equipmentFaceUrl("$root/CharaGraph/f_110.png"))
        assertNull(equipmentFaceUrl("$root/Faces/f_110.png?a=2"))
        assertNull(equipmentFaceUrl("https://private.test/JP/Faces/f_110.png"))
    }
}
