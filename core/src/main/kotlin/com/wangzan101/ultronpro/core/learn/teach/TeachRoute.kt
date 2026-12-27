package com.wangzan101.ultronpro.core.learn.teach

/** A folded route step. [kind] means null indicates the startup/switch step of the synthesis, not a single operation in the demonstration. */
data class RouteStep(val app: String?, val text: String, val kind: TeachKind?)

/** The app actually used in this demonstration. [browser] The caller judges according to the system's default browser and serves only as a prompt. */
data class RouteApp(val packageName: String, val label: String, val browser: Boolean)

data class TeachRoute(
    val steps: List<RouteStep>,
    val apps: List<RouteApp>,
    val folded: List<String>,
) {
    /**
     * The first step to definite 'human operations' is to organize them into the 'ULTRON-PRO approach':
     * Returning to the desktop, finding icons, and opening apps are just to get people into the app. The skills section says "Start/Switch/Return<App>".
     *
     * If the desktop is not recognized ([launcherPackages] is empty), the entire segment is kept as is, without accidentally deleting any steps.
     * If the browser is not recognized, it simply does not give character prompts, so it does not affect folding.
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
                // The window itself is not an operation: it could be a negative screen, input method, or system rebound, so you can't treat that package as the app you need this time.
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
                        out += RouteStep(pkg, (if (pkg in apps) "Back to the source " else "Switched to use ") + name, null)
                }
                lastApp = pkg
                viaLauncher = false
                apps.getOrPut(pkg) { RouteApp(pkg, name, pkg in browserPackages) }
                // The window switch itself is not an operation: it is the result of the previous step or has already been expressed by the composite step.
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
         * It is only used to show people what was omitted and to provide a comparison with the model. Technical notes without package names or windows.
         */
        private fun foldLine(step: TeachStep): String {
            val target = step.nodeName ?: step.viewId
            return when (step.kind) {
                TeachKind.Window -> step.window?.let { "Cut to \"$it\"" } ?: "Switched interfaces"
                TeachKind.Click -> target?.let { "I clicked on \"$it\"" } ?: "He clicked"
                TeachKind.LongClick -> target?.let { "Long press \"$it\"" } ?: "Press and hold once"
                TeachKind.Type -> target?.let { "Entered text in \"$it\"" } ?: "Text entered"
                TeachKind.Scroll -> "Scroll"
            }
        }
    }
}
