package com.example.browser

/**
 * A long-press on a link and/or image, delivered by Gecko's
 * onContextMenu. At least one of [linkUri] / [imageUri] is non-null.
 * [pageUri] is the document base URI, used as Referer when saving an
 * image through the profile proxy.
 */
data class ContextMenuRequest(
    val tabId: String,
    val linkUri: String?,
    val imageUri: String?,
    val pageUri: String?
)

/** How a URI from a page may be treated by link/image actions. */
enum class LinkUriKind {
    /** http/https: may open in a tab or be fetched through the proxy. */
    WEB,

    /** data: payload already on device; saving it needs no network. */
    DATA,

    /** blob: only resolvable inside the originating session. */
    BLOB,

    /** tel:, intent:, market:... never handed to another app. */
    EXTERNAL,

    /** Blank or unparseable. */
    INVALID
}

fun classifyLinkUri(uri: String?): LinkUriKind {
    val trimmed = uri?.trim().orEmpty()
    if (trimmed.isEmpty()) return LinkUriKind.INVALID
    return when (trimmed.substringBefore(':', "").lowercase()) {
        "http", "https" -> LinkUriKind.WEB
        "data" -> LinkUriKind.DATA
        "blob" -> LinkUriKind.BLOB
        // about:blank and friends are not external apps nor web pages.
        "about" -> LinkUriKind.INVALID
        "" -> LinkUriKind.INVALID
        else -> LinkUriKind.EXTERNAL
    }
}

/** True when [uri] may be opened in a (child or other-profile) tab. */
fun isOpenableInTab(uri: String?): Boolean =
    classifyLinkUri(uri) == LinkUriKind.WEB

/**
 * What to do when a page asks for a new window on its own
 * (target="_blank" / window.open()), Option B chosen by Alberto on
 * 2026-12-24: automatic child tabs are off for now, so web URLs load
 * in the current tab instead. Child tabs still open when the user
 * asks for one (long-press menu), which never had the double-session
 * race that crashed the automatic path in proxy profiles. Reverting
 * to automatic child tabs (Option A) means restoring the
 * onNewSession -> child-tab flow removed in this change and fixing
 * that race first.
 */
enum class NewWindowAction {
    /** http/https: load in the current tab, through its fail-closed gate. */
    LOAD_IN_CURRENT_TAB,

    /** tel:, intent:, market:... never handed to another app. */
    REFUSE_EXTERNAL,

    /**
     * about:blank (window.open('') + document.write), data:, blob: or
     * unparseable: refuse with a notice instead of replacing the
     * current page with something that is not a web navigation.
     */
    REFUSE_UNSUPPORTED
}

fun newWindowAction(uri: String?): NewWindowAction =
    when (classifyLinkUri(uri)) {
        LinkUriKind.WEB -> NewWindowAction.LOAD_IN_CURRENT_TAB
        LinkUriKind.EXTERNAL -> NewWindowAction.REFUSE_EXTERNAL
        LinkUriKind.DATA, LinkUriKind.BLOB, LinkUriKind.INVALID ->
            NewWindowAction.REFUSE_UNSUPPORTED
    }

/** How "Guardar imagen" can obtain the bytes for [uri], if at all. */
enum class ImageSaveMode {
    /** Fetch over the network, through the profile's proxy. */
    FETCH_VIA_PROXY,

    /** Decode the data: payload locally; no network at all. */
    DECODE_DATA_URI,

    /** Cannot save without leaving the container; warn instead. */
    BLOCKED
}

fun imageSaveMode(uri: String?): ImageSaveMode = when (classifyLinkUri(uri)) {
    LinkUriKind.WEB -> ImageSaveMode.FETCH_VIA_PROXY
    LinkUriKind.DATA -> ImageSaveMode.DECODE_DATA_URI
    else -> ImageSaveMode.BLOCKED
}

