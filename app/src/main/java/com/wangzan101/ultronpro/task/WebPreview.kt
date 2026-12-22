package com.wangzan101.ultronpro.task

/**
 * What is displayed in the small picture-in-picture window in the web interface (pure logic, [TaskRun] updates every half second by pressing it).
 *
 * The picture of the small window comes from the current label hanging on the web page display. When only reading web pages in the background temporary tag (`web_read_page` with address),
 * There are no labels on the web page display, and the drawing is just a white background: it is not counted on the web page at this time, the small window does not appear, and the suspended capsule is also displayed as a dialogue card;
 * The page is displayed as it is when visible is opened. The page is still on the web page when the user has it (in the process of taking over), but it is not visible.
 */
enum class WebPreview(val open: Boolean) {
    /** Not on the webpage: not included on the webpage, the screen does not move (it has been cleared when changing the interface). */
    Off(false),

    /** On the web page, but there is no visible label (only read in the temporary label in the background): it is not counted on the web page, clear the screen. */
    NoPage(false),

    /** On the web page, the page is in the hands of the user: it is counted on the web page and is not shown on the screen. */
    Hidden(true),

    /** On the web page, there is a visible page: put the latest frame. */
    Frames(true);

    companion object {
        fun of(onWeb: Boolean, hasTab: Boolean, handedOver: Boolean): WebPreview = when {
            !onWeb -> Off
            !hasTab -> NoPage
            handedOver -> Hidden
            else -> Frames
        }
    }
}
