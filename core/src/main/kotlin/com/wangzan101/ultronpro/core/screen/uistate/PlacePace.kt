package com.wangzan101.ultronpro.core.screen.uistate

/** `pace` in site knowledge and app knowledge refers to the browsing speed requirements of this website or app (for the pace in the app, see [com.wangzan101.ultronpro.core.cap.phone.AppPacing]). */
enum class PlacePace {
    /** No special statement. */
    NORMAL,
    /** This website or app limits the browsing speed (you will be blocked if you browse too fast or too much): longer pauses on each page, pages viewed in one task, and fewer screens. */
    CAREFUL;

    companion object {
        /** The value of the site knowledge header (`careful`; not written as null). */
        fun of(value: String?): PlacePace = if (value == "careful") CAREFUL else NORMAL
    }
}
