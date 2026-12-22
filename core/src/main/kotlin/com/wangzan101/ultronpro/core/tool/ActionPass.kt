package com.wangzan101.ultronpro.core.tool

/**
 * Credentials for executing a tool that changes the external world: [ToolDispatcher.execute] requires it. The constructor is internal and cannot be created by the App module;
 * Only the execution entrance (core.action.ActionExecutor) creates it in core, and it is guarded by SingleEntryTest. Read-only calls go to [ToolDispatcher.executeRead].
 */
class ActionPass internal constructor()
