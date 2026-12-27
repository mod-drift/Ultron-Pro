package com.wangzan101.ultronpro.core.screen.uistate

/**
 * The App:[packageName] package name stored in another user (such as an alternate account or work profile), and the user ID of [userId] (specify it when opening),
 * [userName] The name the system assigns to that user (according to the system language, no fixed type; If unreadable, it is empty).
 */
data class AppCopy(val packageName: String, val userId: Int, val userName: String) {
    /** Name shown to the model: "App Name (another copy: the user's name)." */
    fun label(appLabel: String): String = "$appLabel (another copy: ${userName.ifBlank { "user $userId" }})"
}

/**
 * Which other user apps can open ULTRON-PRO, and the listed items. Pure logic, shared by built-in assistant (which users can use which documents) and ULTRON-PRO (listing and verification).
 *
 * Determine whether a user can use it (according to Android's multi-user concept, read UserInfo, UserProperties, and the system's own tag names from UserManager, ignoring the username):
 * 1. First, exclude it, regardless of other options: user type with private; The system's tag name includes HIDDEN or PRIVATE; The system marks it as hidden from other apps
 *    (profileApiVisibility in UserProperties); Guest, Demo, Temporary, Deactivated (tag GUEST / DEMO / EPHEMERAL / DISABLED,
 *    If the tag name cannot be read, use the original tag bits). Private spaces and similar items are never listed or enabled, even if they are running and connected to the current user.
 * 2. Running and unlocked; Not in quiet mode (when work files are paused, it is in quiet mode).
 * 3. Linked to the current user: The profile group (profileGroupId) matches the current user's group, or the system's reported parent user is the current user.
 * 4. And it can be seen that the user type is an alt or work profile: user type with clone, or the system tag name with CLONE, or UserProperties saying it shares media with a parent user,
 *    Or the original working data type android.os.usertype.profile.MANAGED.
 * If you can't read any item, consider it unsatisfactory: better to omit one than to touch the information the user didn't intend to show others.
 */
object AppCopies {
    // UserInfo.FLAG_* (original value); Only used when the system's tag name cannot be read
    const val FLAG_GUEST = 0x4
    const val FLAG_DISABLED = 0x40
    const val FLAG_QUIET_MODE = 0x80
    const val FLAG_EPHEMERAL = 0x100
    const val FLAG_DEMO = 0x200
    private const val EXCLUDED_FLAGS = FLAG_GUEST or FLAG_DISABLED or FLAG_EPHEMERAL or FLAG_DEMO
    private val EXCLUDED_NAMES = setOf("GUEST", "DEMO", "EPHEMERAL", "DISABLED")

    /** UserInfo.NO_PROFILE_GROUP_ID (i.e., UserHandle.USER_NULL): Not in any data group. */
    const val NO_PROFILE_GROUP = -10000
    const val TYPE_MANAGED = "android.os.usertype.profile.MANAGED"

    /**
     * A user tag read by the built-in assistant: [flags] UserInfo, [[flagNames] The name given by the system to these tags (UserInfo.flagsToString, including system-defined flags;
     * If not read, it is null), [type] user type (if not read, null), [profileGroupId] data group, [parentId] the system-reported parent user (if not null),
     * [running] is running, [unlocked] unlocked, [quiet] is in quiet mode, [mediaShared] UserProperties.isMediaSharedWithParent,
     * [hidden] UserProperties indicate that it is hidden from other apps; These two items cannot be read as null.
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

    /** Why users can or cannot use one item; Only [Copy] is available. */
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

    /** The data group where the current user [current] resides; If the current user cannot read or is not in the group, it is itself. */
    fun groupOf(current: Int, users: List<User>): Int =
        users.firstOrNull { it.id == current }?.profileGroupId?.takeIf { it != NO_PROFILE_GROUP } ?: current

    /** The user IDs of the apps that open the app are also available. */
    fun usable(current: Int, users: List<User>): List<Int> {
        val group = groupOf(current, users)
        return users.filter { verdict(it, current, group) == Verdict.Copy }.map { it.id }
    }

    /** A row for diagnostic information: user number, tag (and system-assigned tag name), type, data group, superior, judgment for each user; No name or what was inside. */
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

    /** `dumpsys user` is a list of several user items: the name assigned by the system (in parentheses), and the parent user (parentId). */
    data class Dumped(val flagNames: List<String>?, val parentId: Int?)

    private val DUMP_USER = Regex("""UserInfo\{(\d+):""")
    private val DUMP_PARENT = Regex("""parentId=(-?\d+)""")
    private val DUMP_FLAGS = Regex("""^\s*Flags:\s*-?\d+\s*\(([^)]*)\)""")

    /** Read `dumpsys user`: Tag name and parent user for each user (number); Tag names that cannot be read are null. Used when reflection cannot read the tag name. */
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
     * Another list includes: [apps] Apps that the current user can open (package name, display name), [users] The number of available users (with names),
     * [packages] The package contained within each user. Only list apps that the current user also has (matching apps in the list), sorted by [apps].
     */
    fun copies(apps: List<Pair<String, String>>, users: List<UserProfile>, packages: Map<Int, Set<String>>): List<AppCopy> =
        apps.flatMap { (pkg, _) ->
            users.filter { pkg in packages[it.id].orEmpty() }.map { AppCopy(pkg, it.id, it.name) }
        }
}
