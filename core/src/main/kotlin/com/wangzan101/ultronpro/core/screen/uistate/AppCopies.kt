package com.wangzan101.ultronpro.core.screen.uistate

/**
 * The App installed in another user (information such as clones and work information): [packageName] package name, [userId] the number of the user (use it to specify when opening),
 * [userName] The name given to the user by the system (depends on the system language, does not need to be hard-coded; it will be empty if it cannot be read).
 */
data class AppCopy(val packageName: String, val userId: Int, val userName: String) {
    /** The name given to the model is "App." */
    fun label(appLabel: String): String = "$appLabel (another copy: ${userName.ifBlank { "user $userId" }})"
}

/**
 * Which apps among users can be opened by ULTRON-PRO, as well as the listed ones. Pure logic, built-in assistant (determines which copies are available to users) and ULTRON-PRO (listing, checking) are shared.
 *
 * Determines whether the user can use (read UserInfo, UserProperties and the system itself to mark the name without user name according to the Anjo multi-user concept):
 * 1. Exclude it first, no matter what else: the user type is private; the system tag name is HIDDEN or PRIVATE; the system is marked as hidden from other apps
 * (profileApiVisibility of UserProperties); Guest, Demo, Temporary, Disabled (tagname GUEST / DEMO / EPHEMERAL / DISABLED,
 * If the tag name cannot be read, press the original tag bits). Private spaces and other categories are not listed or opened, even if they are running and connected to the current user.
 * 2. Running and unlocked; not in quiet mode (quiet mode when work data is paused).
 * 3. Connected to the current user: the profile group (profileGroupId) is the same as the current user, or the parent user (parentId) reported by the system is the current user.
 * 4. And it can be seen that it is a clone or work profile: the user type has clone, or the system tag name has CLONE, or UserProperties says it shares media with the superior user,
 * Or the original work profile type android.os.usertype.profile.MANAGED.
 * If any item cannot be read, it will be regarded as unsatisfactory: it is better to leave out one item than to touch the information that the user does not intend to show to others.
 */
object AppCopies {
    // UserInfo.FLAG_* (original value); only used when the system tag name cannot be read
    const val FLAG_GUEST = 0x4
    const val FLAG_DISABLED = 0x40
    const val FLAG_QUIET_MODE = 0x80
    const val FLAG_EPHEMERAL = 0x100
    const val FLAG_DEMO = 0x200
    private const val EXCLUDED_FLAGS = FLAG_GUEST or FLAG_DISABLED or FLAG_EPHEMERAL or FLAG_DEMO
    private val EXCLUDED_NAMES = setOf("GUEST", "DEMO", "EPHEMERAL", "DISABLED")

    /** UserInfo.NO_PROFILE_GROUP_ID (i.e. UserHandle.USER_NULL): not in any data group. */
    const val NO_PROFILE_GROUP = -10000
    const val TYPE_MANAGED = "android.os.usertype.profile.MANAGED"

    /**
     * A user read by the built-in assistant: [flags] UserInfo tags, [flagNames] the names given to these tags by the system (UserInfo.flagsToString, including system-defined ones;
     * If it cannot be read, it will be null), [type] User type (if it cannot be read, it will be null), [profileGroupId] Data group, [parentId] The superior user reported by the system (if it is not read, it will be null),
     * [running] running, [unlocked] unlocked, [quiet] in quiet mode, [mediaShared] UserProperties.isMediaSharedWithParent,
     * [hidden] UserProperties indicates hiding from other apps; these two items are null if they cannot be read.
     */
    data class User(
        val id: Int,
        val flags: Int,
        val type: String?,
        val profileGroupId: Int,
        val running: Boolean,
        val unlocked: Boolean = running,
        val quiet: Boolean = false,
        val mediaShared: Boolean? = null,
        val hidden: Boolean? = null,
        val flagNames: List<String>? = null,
        val parentId: Int? = null,
    )

    /** Why a user can or cannot use a copy; only [Copy] can be used. */
    enum class Verdict { Copy, Self, Private, Flags, Stopped, Locked, Quiet, NotLinked, NotCopy }

    fun verdict(u: User, current: Int, group: Int): Verdict {
        val type = u.type.orEmpty()
        val names = u.flagNames.orEmpty().map { it.uppercase() }
        return when {
            u.id == current -> Verdict.Self
            type.contains("private", ignoreCase = true) || u.hidden == true ||
                names.any { "HIDDEN" in it || "PRIVATE" in it } -> Verdict.Private
            (if (u.flagNames != null) names.any { it in EXCLUDED_NAMES } else u.flags and EXCLUDED_FLAGS != 0) -> Verdict.Flags
            !u.running -> Verdict.Stopped
            !u.unlocked -> Verdict.Locked
            u.quiet || u.flags and FLAG_QUIET_MODE != 0 || "QUIET_MODE" in names -> Verdict.Quiet
            !(u.profileGroupId == group && group != NO_PROFILE_GROUP) && u.parentId != current -> Verdict.NotLinked
            type.contains("clone", ignoreCase = true) || names.any { "CLONE" in it } || u.mediaShared == true || type == TYPE_MANAGED -> Verdict.Copy
            else -> Verdict.NotCopy
        }
    }

    /** The data group where the current user [current] is located; when the current user cannot read or is not in the group, it is itself. */
    fun groupOf(current: Int, users: List<User>): Int =
        users.firstOrNull { it.id == current }?.profileGroupId?.takeIf { it != NO_PROFILE_GROUP } ?: current

    /** The numbers of the users who can open the app inside. */
    fun usable(current: Int, users: List<User>): List<Int> {
        val group = groupOf(current, users)
        return users.filter { verdict(it, current, group) == Verdict.Copy }.map { it.id }
    }

    /** Line for diagnostic information: numbering, tagging (and system-based tagging), type, information group, superior, determination; not containing name and what. */
    fun summary(current: Int, users: List<User>): String {
        val group = groupOf(current, users)
        val others = users.filter { it.id != current }
        val usable = others.count { verdict(it, current, group) == Verdict.Copy }
        if (others.isEmpty()) return "no other users"
        return "${others.size} other, $usable usable: " + others.joinToString("; ") { u ->
            "${u.id} flags=0x${Integer.toHexString(u.flags)}" + (u.flagNames?.let { " (${it.joinToString("|")})" } ?: "") +
                " type=${u.type ?: "?"} group=${u.profileGroupId}" + (u.parentId?.let { " parent=$it" } ?: "") +
                (if (!u.running) " stopped" else if (u.unlocked) " unlocked" else " locked") +
                " -> ${verdict(u, current, group).name.lowercase()}"
        }
    }

    /** Several items of a user in `dumpsys user`: the name given to the mark by the system (in brackets), the parent user (parentId). */
    data class Dumped(val flagNames: List<String>?, val parentId: Int?)

    private val DUMP_USER = Regex("""UserInfo\{(\d+):""")
    private val DUMP_PARENT = Regex("""parentId=(-?\d+)""")
    private val DUMP_FLAGS = Regex("""^\s*Flags:\s*-?\d+\s*\(([^)]*)\)""")

    /** Read `dumpsys user`: the tag name and superior user of each user (number); if the tag name cannot be read, it is null. Used when reflection cannot read the tag name. */
    fun parseDumpsys(output: String): Map<Int, Dumped> {
        val out = linkedMapOf<Int, Dumped>()
        var id: Int? = null
        for (line in output.lineSequence()) {
            val user = DUMP_USER.find(line)
            if (user != null) {
                val u = user.groupValues[1].toInt()
                id = u
                out[u] = Dumped(null, DUMP_PARENT.find(line)?.groupValues?.get(1)?.toInt())
                continue
            }
            val u = id ?: continue
            val flags = DUMP_FLAGS.find(line) ?: continue
            out[u] = out.getValue(u).copy(flagNames = flags.groupValues[1].split('|').map(String::trim).filter(String::isNotEmpty))
        }
        return out
    }

    /**
     * Another list: [apps] Apps that can be opened by the current user (package name, display name), [users] Several users that can be used (with names),
     * [packages] Packages installed in each user. Only list the apps installed by the current user (that match the apps in the list), sorted by [apps].
     */
    fun copies(apps: List<Pair<String, String>>, users: List<UserProfile>, packages: Map<Int, Set<String>>): List<AppCopy> =
        apps.flatMap { (pkg, _) ->
            users.filter { pkg in packages[it.id].orEmpty() }.map { AppCopy(pkg, it.id, it.name) }
        }
}
