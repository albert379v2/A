package com.example

import com.example.browser.ImageSaveMode
import com.example.browser.LinkUriKind
import com.example.browser.classifyLinkUri
import com.example.browser.imageSaveMode
import com.example.browser.isOpenableInTab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkActionsTest {

    @Test
    fun `web schemes are openable in a tab`() {
        assertEquals(LinkUriKind.WEB, classifyLinkUri("https://example.com/a"))
        assertEquals(LinkUriKind.WEB, classifyLinkUri("http://example.com"))
        assertEquals(LinkUriKind.WEB, classifyLinkUri("HTTPS://EXAMPLE.COM"))
        assertTrue(isOpenableInTab("https://example.com"))
    }

    @Test
    fun `external schemes are never opened`() {
        assertEquals(LinkUriKind.EXTERNAL, classifyLinkUri("tel:+521234567890"))
        assertEquals(LinkUriKind.EXTERNAL, classifyLinkUri("intent://scan#Intent;scheme=zxing;end"))
        assertEquals(LinkUriKind.EXTERNAL, classifyLinkUri("market://details?id=x"))
        assertEquals(LinkUriKind.EXTERNAL, classifyLinkUri("mailto:a@b.c"))
        assertFalse(isOpenableInTab("tel:+521234567890"))
        assertFalse(isOpenableInTab("intent://scan"))
    }

    @Test
    fun `blank and schemeless uris are invalid`() {
        assertEquals(LinkUriKind.INVALID, classifyLinkUri(null))
        assertEquals(LinkUriKind.INVALID, classifyLinkUri(""))
        assertEquals(LinkUriKind.INVALID, classifyLinkUri("   "))
        assertEquals(LinkUriKind.INVALID, classifyLinkUri("example.com/path"))
        assertFalse(isOpenableInTab(null))
    }

    @Test
    fun `image save mode keeps bytes inside the container routing`() {
        assertEquals(
            ImageSaveMode.FETCH_VIA_PROXY,
            imageSaveMode("https://cdn.example.com/img.png")
        )
        assertEquals(
            ImageSaveMode.DECODE_DATA_URI,
            imageSaveMode("data:image/png;base64,iVBORw0KGgo=")
        )
        // blob: only exists inside the originating session and external
        // schemes would leave the container: both are refused.
        assertEquals(ImageSaveMode.BLOCKED, imageSaveMode("blob:https://example.com/abc"))
        assertEquals(ImageSaveMode.BLOCKED, imageSaveMode("file:///sdcard/img.png"))
        assertEquals(ImageSaveMode.BLOCKED, imageSaveMode(null))
    }
}
