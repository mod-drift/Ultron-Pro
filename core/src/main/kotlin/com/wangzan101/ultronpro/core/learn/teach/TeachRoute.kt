package com.wangzan101.ultronpro.core.learn.teach

/** A collapsed route step. [kind] is null to indicate the start/switching step of synthesis, not an operation in the demonstration. */
data class RouteStep(val app: String?, val text: String, val kind: TeachKind?)

/** The real App used in this demonstration. [browser] is judged by the caller by the default browser of the system, which is used only as a hint. */
data class RouteApp(val packageName: String, val label: String, val browser: Boolean)

data class TeachRoute(
    val steps: List<RouteStep>,
    val apps: List<RouteApp>,
    val folded: List<String>,
) {
    /**
     * The first step in the process of making the "human operation" known as the "ULTRON-PRO practice" is to:
     * Back to the desktop, find icons, and click on App, just to get people into App, and the skills are "starting / to return to <App>."
     *
     * When the desktop is not recognized ([launcherPackages] is empty), the entire section is retained as it is, without deleting any steps by mistake.
     * When the browser cannot be recognized, the character prompt will not be given and folding will not be affected.
     */
    companion object {
        fun fold(
            steps: List<TeachStep>,
            launcherPackages: Set<String>,
            browserPackages: Set<String>,
            label: (String) -> String,
        ): TeachRoute {
            if (launcherPackages.isEmpty()) return failOpen(steps, browserPackages, label)

            val apps = LinkedHashMap<String, RouteApp>()
            val out = ArrayList<RouteStep>(steps.size)
            val folded = ArrayList<String>()
            var lastApp: String? = null
            var viaLauncher = false

            steps.forEach { step ->
                val pkg = step.packageName
                if (pkg != null && pkg in launcherPackages) {
                    folded += foldLine(step)
                    viaLauncher = true
                    return@forEach
                }
                // The window itself is not an operation: it may be a negative screen, input method, system bomb layer, and it cannot be used as a App for this time.
                if (step.kind == TeachKind.Window) return@forEach
                if (pkg == null) {
                    out += RouteStep(null, teachLine(step), step.kind)
                    return@forEach
                }
                val name = label(pkg).trim().ifEmpty { pkg }
                val previous = lastApp
                when {
                    previous == null && viaLauncher ->
                        out += RouteStep(pkg, "Start $name", null)
                    viaLauncher && pkg == previous ->
                        out += RouteStep(pkg, "Back to $name", null)
                    previous != null && pkg != previous ->
                        out += RouteStep(pkg, (if (pkg in apps) "Back " else "Change ") + name, null)
                }
                lastApp = pkg
                viaLauncher = false
                apps.getOrPut(pkg) { RouteApp(pkg, name, pkg in browserPackages) }
                // Window switching is not an operation in itself: it is the result of the previous step or has already been expressed in a composite step.
                if (step.kind != TeachKind.Window) out += RouteStep(pkg, teachLine(step), step.kind)
            }
            return TeachRoute(out, apps.values.toList(), folded)
        }

        private fun failOpen(
            steps: List<TeachStep>,
            browserPackages: Set<String>,
            label: (String) -> String,
        ): TeachRoute {
            val apps = LinkedHashMap<String, RouteApp>()
            steps.forEach { step ->
                val pkg = step.packageName ?: return@forEach
                apps.getOrPut(pkg) { RouteApp(pkg, label(pkg).trim().ifEmpty { pkg }, pkg in browserPackages) }
            }
            return TeachRoute(
                steps = steps.map { RouteStep(it.packageName, teachLine(it), it.kind) },
                apps = apps.values.toList(),
                folded = emptyList(),
            )
        }

        /**
         * The technical instructions are not intended to be package names or windows.
         */
        private fun foldLine(step: TeachStep): String {
            val target = step.nodeName ?: step.viewId
            return when (step.kind) {
                TeachKind.Window -> step.window?.let { "Cut to \"$it.\"" } ?: "Switch interface"
                TeachKind.Click -> target?.let { "I ordered \"$it.\"" } ?: "I've been lighting"
                TeachKind.LongClick -> target?.let { "It's a long \"$it.\"" } ?: "It was a long push"
                TeachKind.Type -> target?.let { "Entered text in $it" } ?: "Text is entered"
                TeachKind.Scroll -> "Scroll"
            }
        }
    }
}
