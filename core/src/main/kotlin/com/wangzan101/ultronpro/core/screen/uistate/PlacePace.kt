package com.wangzan101.ultronpro.core.screen.uistate

/** Site knowledge and App knowledge [`pace` describe the website or app's requirements for browsing speed (see [com.wangzan101.ultronpro.core.cap.phone.AppPacing]] for the app's rhythm). */
enum class PlacePace {
    /** No special explanation. */
    NORMAL,
    /** This website or app limits browsing speed (reading too fast, too many will get blocked): pausing longer per page, fewer pages and screens per task. */
    CAREFUL;

    companion object {
        /** The value of the site knowledge header (`careful`; Do not write as null). */
        fun of(value: String?): PlacePace = if (value == "careful") CAREFUL else NORMAL
    }
}
