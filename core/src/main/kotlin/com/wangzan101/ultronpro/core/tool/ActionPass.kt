package com.wangzan101.ultronpro.core.tool

/**
 * Credentials for executing a tool that will change the outside world: [ToolDispatcher.execute] Take it. The constructor is internal, but the App module cannot be built;
 * In core, only the execution entry (core.action.ActionExecutor) creates it, guarded by SingleEntryTest. Read-only call goes [ToolDispatcher.executeRead].
 */
class ActionPass internal constructor()
