package com.wangzan101.ultronpro.ui

import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.core.assembly.knownTools
import com.wangzan101.ultronpro.core.assembly.legacyNames
import com.wangzan101.ultronpro.core.tool.LegacyNames
import com.wangzan101.ultronpro.core.tool.ToolIndex
import com.wangzan101.ultronpro.core.tool.Verb

/**
 * The term 'tool' in the interface: extracting interface language resources based on the tool's action [Verb] (stable code); If the same action appears differently on different interfaces, list them by tool.
 * If you can't find any (plugins or other external tools), only show the label in the declaration; if none are found, show the tool name.
 * The old name in the runtime record before the change is recognized as the current tool by [legacy].
 *
 * The first time a tool declaration is created, all toolsets must be initialized (over a second after the real machine debug package), so only when you first call out the name of a tool is you create it:
 * Starting and opening conversations is just a "backup" place, no longer waiting in the main thread. Subsequent re-extraction takes almost no time.
 */
class ToolLabels(tools: () -> ToolIndex = ::knownTools, legacy: () -> LegacyNames = ::legacyNames) {
    constructor(tools: ToolIndex) : this({ tools })

    private val tools by lazy(tools)
    private val legacy by lazy(legacy)

    fun label(tool: String): String {
        val info = tools[tool] ?: legacy.resolve(tool)?.let { tools[it] }
        val res = info?.let { BY_NAME[it.name] ?: BY_VERB[it.verb] }
        return res?.let { tr(it) } ?: info?.label ?: tool
    }

    companion object {
        /** The same action is described differently on different interfaces as a tool, named according to the tool name. */
        val BY_NAME: Map<String, Int> = mapOf(
            "web_wait_for" to R.string.tool_wait_page,
        )

        /** Action → Interface text; Chinese resources and tool declarations have labels that match every word (ToolLabelsTest checks every tool that declares a label). */
        val BY_VERB: Map<Verb, Int> = mapOf(
            Verb.ListApps to R.string.tool_list_apps,
            Verb.LaunchApp to R.string.tool_open_app,
            Verb.TakeUserApp to R.string.tool_take_user_app,
            Verb.PresentToUser to R.string.tool_present_to_user,
            Verb.ShareText to R.string.tool_share_text,
            Verb.ShareAudio to R.string.tool_share_audio,
            Verb.ShareImage to R.string.tool_share_image,
            Verb.AudioGenerate to R.string.tool_audio_generate,
            Verb.AudioSave to R.string.tool_audio_save,
            Verb.AudioTranscribe to R.string.tool_audio_transcribe,
            Verb.Speak to R.string.tool_speak,
            Verb.ShareVideo to R.string.tool_share_video,
            Verb.VideoGenerate to R.string.tool_video_generate,
            Verb.VideoFrames to R.string.tool_video_frames,
            Verb.VideoInfo to R.string.tool_video_info,
            Verb.VideoSave to R.string.tool_video_save,
            Verb.SetAlarm to R.string.tool_set_alarm,
            Verb.SetTimer to R.string.tool_set_timer,
            Verb.ShowAlarms to R.string.tool_show_alarms,
            Verb.AddCalendarEvent to R.string.tool_add_calendar_event,
            Verb.BulkAddCalendarEvents to R.string.tool_calendar_bulk_insert,
            Verb.SetWheel to R.string.tool_set_wheel,
            Verb.PhoneFind to R.string.tool_scroll_find,
            Verb.WaitFor to R.string.tool_wait_condition,
            Verb.PhoneEvent to R.string.tool_wait_event,
            Verb.PhoneExtract to R.string.tool_extract,
            Verb.PhoneDialog to R.string.tool_check_dialog,
            Verb.PhoneGesture to R.string.tool_gesture,
            Verb.PhoneCommand to R.string.tool_shell,
            Verb.RootCommand to R.string.tool_root,
            Verb.CallState to R.string.calls_tool_state,
            Verb.CallDial to R.string.calls_tool_dial,
            Verb.CallAnswer to R.string.calls_answer,
            Verb.CallHangup to R.string.calls_tool_hangup,
            Verb.CallTakeover to R.string.calls_takeover,
            Verb.Query to R.string.tool_find_element,
            Verb.Collect to R.string.tool_collect,
            Verb.PhoneRun to R.string.tool_phone_run,
            Verb.ListDeviceFiles to R.string.tool_list_device_files,
            Verb.SearchDeviceFiles to R.string.tool_search_device_files,
            Verb.CopyDeviceFile to R.string.tool_copy_device_file,
            Verb.CopyMediaToWorkspace to R.string.tool_copy_media,
            Verb.RunCommand to R.string.tool_process_files,
            Verb.RunBundledScript to R.string.tool_run_script,
            Verb.ReadFile to R.string.tool_read_file,
            Verb.ViewImage to R.string.tool_view_image,
            Verb.WriteFile to R.string.tool_write_file,
            Verb.SearchFiles to R.string.tool_search_files,
            Verb.EditFile to R.string.tool_edit_file,
            Verb.ListFiles to R.string.tool_list_files,
            Verb.JobStatus to R.string.tool_job_status,
            Verb.JobOutput to R.string.tool_job_output,
            Verb.JobStop to R.string.tool_job_stop,
            Verb.ShareFile to R.string.tool_hand_over_file,

            Verb.PhoneDataRead to R.string.tool_phone_data_read,
            Verb.PhoneDataWrite to R.string.tool_phone_data_write,
            Verb.SmsSend to R.string.tool_sms_send,
            Verb.ImageGenerate to R.string.tool_image_generate,
            Verb.ImageEdit to R.string.tool_image_edit,
            Verb.ImageSave to R.string.tool_image_save,
            Verb.Navigate to R.string.tool_open_page,
            Verb.WebSearch to R.string.web_search_action,
            Verb.Tabs to R.string.tool_switch_tab,
            Verb.SiteMode to R.string.tool_switch_version,
            Verb.KeepOpen to R.string.tool_keep_page,
            Verb.AppAfterTask to R.string.tool_app_after_task,
            Verb.WebFetch to R.string.tool_read_page,
            Verb.ReadPage to R.string.tool_read_page,
            Verb.Downloads to R.string.tool_downloads,
            Verb.Capture to R.string.tool_network,
            Verb.EvaluateJs to R.string.tool_read_script,
            Verb.SiteCommand to R.string.tool_site_command,
            Verb.Upload to R.string.tool_upload,
            Verb.HandleObstacle to R.string.tool_obstacle,
            Verb.KnowledgeSearch to R.string.tool_find_knowledge,
            Verb.SkillSearch to R.string.tool_find_skill,
            Verb.KnowledgeRead to R.string.tool_read_knowledge,
            Verb.SkillRead to R.string.tool_read_skill,
            Verb.SkillSave to R.string.tool_save_skill,
            Verb.SkillImport to R.string.tool_import_skill,
            Verb.MemorySearch to R.string.tool_memory_search,
            Verb.MemorySave to R.string.tool_memory_save,
            Verb.MemoryEdit to R.string.tool_memory_edit,
            Verb.SettingsList to R.string.tool_list_settings,
            Verb.SettingsSet to R.string.tool_set_setting,
            Verb.SelfStatus to R.string.tool_ultronpro_status,
            Verb.SelfOpenScreen to R.string.tool_ultronpro_open_screen,
            Verb.SelfOpenFile to R.string.tool_ultronpro_open_file,
            Verb.SelfNotify to R.string.tool_ultronpro_notify,
            Verb.SelfCopy to R.string.tool_ultronpro_copy,
            Verb.SelfOpenBrowser to R.string.tool_ultronpro_open_in_browser,
            Verb.SelfSearch to R.string.tool_ultronpro_search_in_browser,
            Verb.SelfSites to R.string.tool_ultronpro_sites,
            Verb.SelfUserPage to R.string.tool_ultronpro_user_page,
            Verb.SelfLogin to R.string.tool_ultronpro_login_site,
            Verb.SelfConfirmLogin to R.string.tool_ultronpro_confirm_login,
            Verb.SelfFavorites to R.string.tool_ultronpro_favorites,
            Verb.EndNotDone to R.string.tool_explain_failure,
            Verb.AskUser to R.string.tool_ask_user,
            Verb.HandToUser to R.string.tool_takeover,
            Verb.RequestConfirmation to R.string.tool_confirm,
            Verb.Wait to R.string.tool_wait,
            Verb.Diagnose to R.string.tool_diagnose,
            Verb.Back to R.string.tool_back,
            Verb.PressKey to R.string.tool_press_key,
            Verb.Observe to R.string.tool_observe,
            Verb.ListElements to R.string.tool_list_elements,
            Verb.Screenshot to R.string.tool_screenshot,
            Verb.Scroll to R.string.tool_scroll,
            Verb.Swipe to R.string.tool_swipe,
            Verb.Tap to R.string.tool_tap,
            Verb.TypeText to R.string.tool_type,
            Verb.ClearText to R.string.tool_clear,
            Verb.ChannelSendOwner to R.string.tool_channel_owner,
            Verb.MiniAppOpen to R.string.tool_miniapp_open,
            Verb.MiniAppQuery to R.string.tool_miniapp_query,
            Verb.MiniAppRun to R.string.tool_miniapp_run,
            Verb.MiniAppUndo to R.string.tool_miniapp_undo,
            Verb.MiniAppSave to R.string.tool_miniapp_save,
            Verb.OpenLink to R.string.tool_open_link,
            Verb.SpawnAgent to R.string.tool_spawn_agent,
            Verb.ScheduleTask to R.string.tool_schedule_task,
            Verb.ProfileEdit to R.string.tool_profile_edit,
            Verb.DoEach to R.string.tool_do_each,
            Verb.HistoryRead to R.string.tool_history_read,
            Verb.NoticesRead to R.string.tool_notices_read,
            Verb.ViewUserScreen to R.string.tool_view_user_screen,
            Verb.ViewPastScreens to R.string.tool_view_past_screens,
            Verb.Describe to R.string.tool_describe_screen,
            Verb.FindVisually to R.string.tool_find_visually,
            Verb.Script to R.string.tool_web_script,
            // When called by MCP, the connector name is displayed on the interface; here only mouse and keyboard operations on the webpage are handled
            Verb.Interact to R.string.tool_web_interact,
            Verb.TaskMemorySearch to R.string.tool_task_memory_search,
            Verb.TaskMemoryTimeline to R.string.tool_task_memory_timeline,
            Verb.TaskMemoryStep to R.string.tool_task_memory_step,

            Verb.UpdateDeviceDirectoryDescription to R.string.tool_update_directory_description,
        )
    }
}
