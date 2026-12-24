package com.example

import com.example.browser.ImageSaveMode
import com.example.browser.LinkUriKind
import com.example.browser.NewWindowAction
import com.example.browser.classifyLinkUri
import com.example.browser.imageSaveMode
import com.example.browser.isOpenableInTab
import com.example.browser.newWindowAction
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
    fun `automatic new windows load web urls in the current tab`() {
        // Option B: target="_blank" / window.open() with a web URL
        // navigates the current tab instead of spawning a child tab.
        assertEquals(
            NewWindowAction.LOAD_IN_CURRENT_TAB,
            newWindowAction("https://www.etsy.com/your/purchases")
        )
        assertEquals(
            NewWindowAction.LOAD_IN_CURRENT_TAB,
            newWindowAction("http://example.com")
        )
        assertEquals(
            NewWindowAction.LOAD_IN_CURRENT_TAB,
            newWindowAction("HTTPS://EXAMPLE.COM/a?b=c")
        )
    }

    @Test
    fun `automatic new windows refuse external schemes`() {
        assertEquals(NewWindowAction.REFUSE_EXTERNAL, newWindowAction("tel:+521234567890"))
        assertEquals(NewWindowAction.REFUSE_EXTERNAL, newWindowAction("intent://scan"))
        assertEquals(NewWindowAction.REFUSE_EXTERNAL, newWindowAction("market://details?id=x"))
        assertEquals(NewWindowAction.REFUSE_EXTERNAL, newWindowAction("mailto:a@b.c"))
    }

    @Test
    fun `automatic new windows refuse non-web payloads without replacing the page`() {
        // window.open('') + document.write, data: and blob: must not
        // replace the current page; they are refused with a notice.
        assertEquals(NewWindowAction.REFUSE_UNSUPPORTED, newWindowAction("about:blank"))
        assertEquals(NewWindowAction.REFUSE_UNSUPPORTED, newWindowAction("about:config"))
        assertEquals(
            NewWindowAction.REFUSE_UNSUPPORTED,
            newWindowAction("data:text/html,<h1>hola</h1>")
        )
        assertEquals(
            NewWindowAction.REFUSE_UNSUPPORTED,
            newWindowAction("blob:https://example.com/abc")
        )
        assertEquals(NewWindowAction.REFUSE_UNSUPPORTED, newWindowAction(""))
        assertEquals(NewWindowAction.REFUSE_UNSUPPORTED, newWindowAction(null))
        // about: is neither an external app nor openable in a tab.
        assertEquals(LinkUriKind.INVALID, classifyLinkUri("about:blank"))
        assertFalse(isOpenableInTab("about:blank"))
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

