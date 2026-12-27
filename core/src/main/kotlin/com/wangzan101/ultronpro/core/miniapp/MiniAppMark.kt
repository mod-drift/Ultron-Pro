package com.wangzan101.ultronpro.core.miniapp

/**
 * In one round of dialogue, ULTRON-PRO did something with a small app, with the dialogue page highlighted below the answer (Design Draft §8.4):
 * [[batch] means the mini application was saved (created or modified, and painted as a mini application card); if not null, it means a batch was written inside (drawn as "Recorded<Name> · Revoke").
 * [name] was the name at that time (the app was later renamed and deleted, but the records still show it as it was then). Only for the interface, not for the model's context.
 */
@kotlinx.serialization.Serializable
data class MiniAppMark(val id: String, val name: String, val batch: Long? = null)
