package com.wangzan101.ultronpro.core.miniapp

/**
 * One thing ULTRON-PRO did with a small application in a round of dialogue, the dialogue page is drawn below the answer (design draft §8.4):
 * [batch] Yes null It's a small application. null It's a piece of it.<Name> · The blogger says:
 * [name] is the current name (the mini app was later renamed or deleted, but the record is still the current name). Only the interface is shown, and the upper part of the model is not fed.
 */
@kotlinx.serialization.Serializable
data class MiniAppMark(val id: String, val name: String, val batch: Long? = null)
