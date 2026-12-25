package com.yeah.modelpulse.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class VendorsTest {

    @Test
    fun `覆盖 24 家厂商，海外与国产各 12 家`() {
        assertEquals(24, Vendors.all.size)
        assertEquals(12, Vendors.inRegion(Region.OVERSEAS).size)
        assertEquals(12, Vendors.inRegion(Region.DOMESTIC).size)
        assertEquals(24, Vendors.inRegion(null).size)
    }

    @Test
    fun `厂商 ID 唯一且可查询`() {
        val ids = Vendors.all.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        ids.forEach { assertNotNull(Vendors.byId(it)) }
    }

    @Test
    fun `厂商 ID 为小写标准格式`() {
        Vendors.all.forEach { assertEquals(it.id, it.id.lowercase()) }
    }
}
