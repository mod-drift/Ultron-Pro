package com.wangzan101.ultronpro.shell;

import android.app.PendingIntent;
import android.content.Intent;
import android.os.ParcelFileDescriptor;
import android.os.Bundle;
import android.os.IBinder;
import android.view.Surface;

// Runs a permanent service in the shell identity (uid 2000) process: an in-house assistant who is drawn from a wireless debugging.
interface IUltronProShell {
    int createDisplay(in Surface surface, int width, int height, int dpi) = 1;
    void releaseDisplay(int displayId) = 2;
    // 0=Started 1=The user is using the App on the home screen (do not start, do not disturb the home screen) 2=There is no entry to launch 3=Error
    int startApp(int displayId, String packageName) = 3;
    int topTaskId(int displayId) = 4;
    boolean moveTask(int taskId, int displayId) = 5;
    boolean injectKey(int displayId, int keyCode) = 6;
    boolean injectTap(int displayId, int x, int y) = 7;
    boolean setAudioMuted(String packageName, boolean muted) = 8;
    // Cold Start: Finish the App process before it is started; return value is the same as startApp, and the user is not ending and returns 1 when the main screen is used;
    // The App does not end when there are tasks outside the ULTRON-PRO screen. It starts normally and returns to 4.
    int restartApp(int displayId, String packageName) = 9;
    // The package 's current PLAY_AUDIO mode (allow/ignore/default...); return of null cannot be read
    String getAudioMode(String packageName) = 10;
    // Sets the PLAY_AUDIO back to the specified mode; restores the ULTRON-PRO by a lasting record after the ULTRON-PRO exits abnormally
    boolean setAudioMode(String packageName, String mode) = 11;
    //The screen where the task is located; the task no longer exists and returns -1
    int displayOfTask(int taskId) = 12;
    //The package to which the top page of the task belongs; if the task does not exist, return null
    String packageOfTask(int taskId) = 13;
    // Sets the clipboard as a shell to this plain text (the "replicated" float of the non-ball system) for pasting to a carefully entered editing area.
    // Content is marked as sensitive (API 33+). The original clipboard is written before the first setting; it is not moved when the original clipboard is not read. Return 0=1 has been set up = the original clipboard (unchanged) 2= error
    int setClipText(String text) = 14;
    // Revert the clipboard before setClipText (previously empty); remain intact and considered complete when changed by the user, and keep records and return to false until next time
    boolean restoreClip() = 15;
    // Opens a link or an Andre settings page (action opens uri when it is empty; packageName limits which App opens).
    // Return value to startApp, and 5=No App to open 6=link not allowed; dissolute App not start and return 1 when the main screen is active
    int startView(int displayId, String action, String uri, String packageName) = 17;
    // The ULTRON-PRO virtual screen where the package is based (a parallel task check conflict); does not return -1 on any part of the ULTRON-PRO screen
    int displayOfPackage(String packageName) = 18;
    // Text of the setClipText user clipboard (previously empty or not empty); no return to null to return. Save for ULTRON-PRO encryption, process is returned after killing
    String savedClipText() = 19;
    // Clipboard is still a ULTRON-PRO in which to put it, and replace the original text of the user, original (empty of the empty string); it is replaced by the user and remains intact
    // Reverted, user replaced or no return to true is required; failed to read or write back to false at this time, caller retains encrypted bottom
    boolean restoreClipText(String original, String ours) = 20;
    // The process that you are serving [uid, pid]; ULTRON-PRO takes the embedded assistant, and Binder confirms it is in the process that you are about to hand over
    int[] identity() = 21;
    // Remove ULTRON-PRO, the changes left by this binding (revert clipboard, unsilver, release all virtual screens), process not quit; internal assistants use when untie
    void releaseAll() = 22;
    // shell, a bugging package for ULTRON-PRO itself (the abstract name webview_devtools_remote_<pid>, pid is a ULTRON-PRO process),
    // Hand back the attached patch; name is irregular or not connected to return to null. ULTRON-PRO is used when the system stops the connection itself
    ParcelFileDescriptor openDevtoolsSocket(String name) = 23;
    // In the context of the virtual screen that has been built for this task, execute the command as shell; return exitCode and output.
    Bundle runSystemCommand(int displayId, String command) = 24;
    // Full class name for current virtual screen top Activity; return null if no task exists.
    String topActivity(int displayId) = 25;
    // Turn Ctrl+ (A Select, V Paste only) to this screen: 0=Play Undelivered 1=Full Key delivered 2= probably only partially delivered
    int injectCtrlKey(int displayId, int keyCode) = 26;
    // Output of `pm list users` as is; null on error
    String listUsers() = 27;
    // Unmodified output of `pm list packages --user <userId>`; null on error
    String listPackages(int userId) = 28;
    // The package was self-contained (including updated system App); returned to false could not be traced
    boolean isSystemPackage(String packageName) = 29;
    // Share a text with the package (ACTION_SEND text/plain, EXTRA_TEXT) and start it on this screen; return value to startApp, and 5 = page where the package is not shared with text;
    // The package is not started on a task on the main screen and returns to 1
    int startShare(int displayId, String packageName, String text) = 30;
    //Start at the main screen from now on windowMs: Record all the tasks that have been changed at the top of the main screen during this period (see mainArrivals); return to the top task of the main screen at this moment, if there is no task, it will be -1.
    // Agent is called before each action: When the App does not start from its own page on the ULTRON-PRO screen, but opens another App from the background, the system puts it on the home screen, and ULTRON-PRO recognizes and moves it back accordingly.
    int watchMainScreen(int windowMs) = 31;
    //After sinceUptimeMs(SystemClock.uptimeMillis), the main screen pops up to the top task, arranged in order; see MainScreenWatch.toBundle for the field. Error is null
    Bundle mainArrivals(long sinceUptimeMs) = 32;
    // The user to whom the task belongs (the avatar and work profile are other users); the task does not exist and returns -1
    int userOfTask(int taskId) = 33;
    // Yes. UltronPro A touch on your own screen with a finger.:times[i] milliseconds(Relatively press)♪ And the fingers are in ♪ (xs[i], ys[i]);First point press,Last dot lift.
    // Type-by-time injection, return only after bet (up to approximately 10 seconds); not a screen, parameter wrong or failed to press injection of false
    boolean injectStroke(int displayId, in int[] xs, in int[] ys, in long[] times) = 34;
    // System actions (set alarms, timers, open alarm lists, open prefilled new calendars, see SystemIntents; none other intent is activated) are activated to this screen.
    // Start as shell first; the page to be taken over requires the permissions that ULTRON-PRO has (such as setting an alarm clock) and the shell does not have it, instead issue asUltronPro (start as ULTRON-PRO,
    // Screen is still this block. Returns value with startView:5=no page connection, 6=not listed; transferred App does not start and returns 1 when the main screen is active
    int startSystemAction(int displayId, in Intent intent, in PendingIntent asUltronPro) = 35;
    // Run a setup command (authorization, accessibility list, etc.; the same as the paired wireless debugging run) as a shell, not limited to a certain screen; return exitCode and output.
    // The only way to get this kind of order is through this is when the assistant computer is created by USB and does not match the wireless debugging
    Bundle runCommand(String command) = 36;
    // Should the assistant pull up the ULTRON-PRO process after it is killed (RestoreWish.flags: 1=pull up 2=write back to the accessibility service before pulling up).
    // The assistant could not read the ULTRON-PRO settings, only this last one; ULTRON-PRO is handed over once every time it is connected and has changed its mind
    void setRestoreWish(int flags) = 37;
    // The other users that can open the App inside (diverse, job profile type; rule: AppCopies): users=int[ ] number, summary=line for diagnostic information
    // (Number, tag, type, data group, excluding name and installed content); if the user cannot be read, it is null
    Bundle appCopyUsers() = 38;
    // Opens the package in another user, userId, and starts the screen; only the appCopyUsers lists are recognized, and the others return 8. The return value is the same as startApp /KK5KT.
    //On the main screen and ULTRON-PRO, the occupation on the other screen only looks at this one (package name + user): the user does not block this one when using the original one on the main screen, and vice versa.
    // cold ends only this user process, and the other is not moving; userId is ULTRON-PRO's own user equal to startApp / restartApp
    int startAppInUser(int displayId, String packageName, int userId, boolean cold) = 39;
    // ULTRON-PRO virtual screen where the task is in the userId; does not return -1 on any part of the ULTRON-PRO screen
    int displayOfPackageInUser(String packageName, int userId) = 40;

    // Main screen device preparation, separate from the virtual screen button whitelist; credentials are only passed in through Binder, not through the shell command line.
    boolean wakeDevice() = 41;
    boolean dismissDeviceKeyguard() = 42;
    // clear=The number of existing characters to be deleted before input (the empty box is 0 to avoid the empty box DEL to close the password page on some systems)
    boolean enterDeviceCredential(int kind, in byte[] credential, int clear) = 43;

    // Same getAudioMode / setAudioMuted / setAudioMode,It's working. userId The one from the user.(Differing, job information);
    // userId is the same number of users as ULTRON-PRO itself. PLAY_AUDIO is split by package + user, both without prejudice
    String getAudioModeInUser(String packageName, int userId) = 44;
    boolean setAudioMutedInUser(String packageName, int userId, boolean muted) = 45;
    boolean setAudioModeInUser(String packageName, int userId, String mode) = 46;
    // The package (the userId) has a visible task on the main screen, that is, the user is using it on the main screen; returns to true when it is not visible
    boolean visibleOnMainScreen(String packageName, int userId) = 47;

    //End of task: Process the App on this screen according to rules (see AppsAfterTask), and then release this screen. The remaining ones are moved to the home screen and ranked at the end (not in front of the user’s eyes).
    // The sound and screens in the close are off. keep2KTT3KT is a modeled key (package name, another is a package name @ user).
    // Back AppsAfterTask.KEY_* :kept=Keys left,closed=Turn off the key:"Why?",note=I can't move the one that's the reason.(It's empty.)No. No. UltronPro The screen is null
    Bundle finishDisplay(int displayId, in String[] keep, in String[] close) = 48;
    // The security lock screen also stopped at the time of notifying / fingerprint pages, and directed to general slide of SystemUI; not supported.
    boolean revealDeviceCredential() = 49;

    // Enter a printable ASCII as a keyboard event only in the virtual screen of ULTRON-PRO, the specified front task; do not send control characters
    // 0=Not sent 1=All events have been delivered 2=Delivery is uncertain (only the prefix may be entered)
    int injectAsciiText(int displayId, int taskId, String packageName, String text) = 50;

    // A direct click on SystemUI for the biometric priority lock page, such as the "Clock with a password" retreat button; it is not supported.
    boolean revealDeviceCredentialTap(int x, int y) = 51;

    // Telephones are independent of call control. 0=Auto, 1=Attendance Operator Audio, 2=AndroidPSTN redirection.
    Bundle probeCallAudio(int mode) = 52;
    // Only ACTIVE operator calls; each owner call is independent and stops when the owner dies. The downstream readable/upstream writable anonymous pipes are mono PCM16LE.
    Bundle openCallAudio(int mode, IBinder owner) = 53;
    void stopCallAudio(IBinder owner) = 54;
    boolean flushCallAudio(IBinder owner) = 55;
    Bundle callAudioStats(IBinder owner) = 56;

    // Read only regular Download files on top. Turn pages by filename and accept only single filenames when opening.
    Bundle listFiles(String afterName, int limit) = 57;
    Bundle openFile(String name) = 58;
    Bundle searchFiles(String name, String extension, long modifiedAfter, long modifiedBefore, int maxResults, int maxEntries, int timeoutMs) = 59;
    Bundle setDeviceFilePolicy(int protocol, String session, long revision, boolean enabled) = 60;

    // Shares a file in the workspace with a package: ACTION_SEND + EXTRA_STREAM, content URI has been authorized to read; only open the shared page without sending it.
    int startShareFile(int displayId, String packageName, String uri, String mime, String text) = 61;

    // Resize the ULTRON-PRO virtual screen in situ and replace the Surface that receives the screen, keeping the task on the screen.
    boolean resizeDisplay(int displayId, in Surface surface, int width, int height, int dpi) = 62;

    // Finds the same App job, specifying the screen, re-main screen, and other screens first. Returns [taskId, displayId], no task empty, reading failed as null.
    @nullable int[] findTaskForPackage(String packageName, int userId, int displayId) = 63;

    // Read the text on the clipboard at this moment as a shell (the shell has the permission to read the clipboard in the background); if it is empty or cannot be read, it is null
    @nullable String readClipText() = 64;

    // The recording system is playing sound. seconds sec,WAV Write to the pipe for return;info In there. source(playback_capture / submix)..can't open up for null。
    @nullable ParcelFileDescriptor recordSystemAudio(int seconds, out Bundle info) = 65;

    // This service runs on root (uid 0) (root mode of Shizuku): a built-in assistant is down to shell, which is debugged as a provider;
    // The nonce is passed through the standard input of the new process, without entering the command line. Returns false if it is not root or cannot get up.
    boolean startShellHelper(String apkPath, String packageName, int appUid, String certPin, String nonce) = 66;

    // Real-time streaming of single-finger or multi-finger touch events, sent to ULTRON-PRO for its own screen; hand-held and cancelled pending processing.
    boolean injectTouchEvent(int displayId, int action, long downTime, long eventTime, in int[] pointerIds, in float[] xs, in float[] ys) = 67;

    // Results of the latest key injection (injectKey, injectCtrlKey, injectAsciiText, etc.) with values from core
    // 0=has not been injected yet 1=delivered successfully 2=rejected by the system with missing INJECT_EVENTS 3=has not been injected yet, but the assistant does not have INJECT_EVENTS
    int keyInjectState() = 68;

    // Keys (the mute key: the original one is the package name, the other one is package name@user) and the App on the screen displayId of ULTRON-PRO, the key that is actually making sound at the moment:
    // The system does not report the player's silent cause (Anjo 14 before) or is not readable by null
    @nullable String[] audibleApps(int displayId, in String[] keys) = 69;

    // The second way when PLAY_AUDIO cannot be stopped: apply a mute curve to the player playing in this App (the one with userId) at the moment; apply at least one and return true.
    // Remove PLAY_AUDIO when restoring this App
    boolean silencePlayers(String packageName, int userId) = 70;

    // Following the earlier destruction service number; AIDL requires either full method or no number
    void destroy() = 16777114;
}
