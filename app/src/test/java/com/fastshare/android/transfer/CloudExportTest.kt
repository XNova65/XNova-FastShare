package com.fastshare.android.transfer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CloudExportTest {
    private val pptx = "application/vnd.openxmlformats-officedocument.presentationml.presentation"

    @Test
    fun anOfficeFileIsPreferredSoItStaysEditable() =
        assertEquals(pptx, CloudExport.pick(listOf("application/pdf", "text/plain", pptx)))

    @Test
    fun aPdfWhenNoOfficeFileIsOffered() =
        assertEquals("application/pdf", CloudExport.pick(listOf("image/png", "application/pdf")))

    @Test
    fun otherwiseTheFirstRealTypeOffered() =
        assertEquals("image/png", CloudExport.pick(listOf("*/*", "image/png", "text/plain")))

    @Test
    fun nothingOfferedIsNoExport() {
        assertNull(CloudExport.pick(emptyList()))
        assertNull(CloudExport.pick(listOf("*/*", "image/*")))
    }

    @Test
    fun theNameGetsTheExportsExtensionOnce() {
        assertEquals("Talk.pptx", CloudExport.nameFor("Talk", "pptx"))
        assertEquals("Talk.pptx", CloudExport.nameFor("Talk.pptx", "pptx"))
        assertEquals("Budget 2024.xlsx", CloudExport.nameFor("Budget 2024", "xlsx"))
    }
}
