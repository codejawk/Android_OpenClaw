package com.example.aiagent.tools

import android.content.Context
import com.example.aiagent.LiteRtEngine
import kotlinx.coroutines.runBlocking

/**
 * AndroidToolSet — facade that aggregates all modularised tool classes.
 *
 * Every public method here maps directly to an intent handled by ToolDispatcher.
 * Adding a new capability: implement it in the appropriate tool class, then
 * expose it here with a single delegation line.
 *
 * Call [setLiteRtEngine] after the LLM finishes initializing so VisionSearchTool
 * can use Gemma 4's vision capabilities for UI grounding.
 */
class AndroidToolSet(private val context: Context) {

    // Tool instances
    private val launcherTool    = LauncherTool(context)
    private val systemTool      = SystemTool(context)
    private val cameraTool      = CameraTool(context)
    private val communicationTool = CommunicationTool(context)
    private val alarmTool       = AlarmTool(context)
    private val searchTool      = SearchTool(context, launcherTool)

    /**
     * Injects the LiteRtEngine so VisionSearchTool can take screenshots and
     * run Gemma 4 vision queries for UI element grounding.
     * Must be called after LiteRtEngine.initialize() completes.
     */
    fun setLiteRtEngine(engine: LiteRtEngine) {
        searchTool.liteRtEngine = engine
        communicationTool.liteRtEngine = engine
    }
    private val phoneTool       = PhoneTool(context)
    private val storageTool     = StorageTool(context)
    private val batteryTool     = BatteryTool(context)
    private val appManagerTool  = AppManagerTool(context)
    private val uiActionTool    = UiActionTool(context)

    // ── System Status & Info ──────────────────────────────────────────────────
    fun get_device_info()          = systemTool.get_device_info()
    fun open_storage_settings()    = systemTool.open_storage_settings()
    fun get_battery_level()        = systemTool.get_battery_level()

    // ── Settings toggles ──────────────────────────────────────────────────────
    fun toggle_wifi(state: String)      = systemTool.toggle_wifi(state)
    fun toggle_bluetooth(state: String) = systemTool.toggle_bluetooth(state)
    fun open_settings()                 = systemTool.open_settings()
    fun toggle_flashlight(state: String)= systemTool.toggle_flashlight(state)

    // ── Camera ────────────────────────────────────────────────────────────────
    fun open_camera(mode: String = "photo", facing: String = "back", afterSeconds: Int = 0) =
        cameraTool.open_camera(mode, facing, afterSeconds)
    fun record_video(duration: Int = 10, facing: String = "back") =
        cameraTool.record_video(duration, facing)

    // ── Communication ─────────────────────────────────────────────────────────
    fun add_contact(name: String, phone: String)           = communicationTool.add_contact(name, phone)
    fun delete_contact(target: String)                     = communicationTool.delete_contact(target)
    fun make_call(target: String)                          = communicationTool.make_call(target)
    fun send_sms(phone: String, message: String)           = communicationTool.send_sms(phone, message)
    fun send_whatsapp(recipient: String, message: String)  = communicationTool.send_whatsapp(recipient, message)
    fun whatsapp_call(recipient: String)                   = communicationTool.whatsapp_call(recipient, isVideo = false)
    fun whatsapp_video_call(recipient: String)             = communicationTool.whatsapp_call(recipient, isVideo = true)
    fun send_email(to: String, subject: String, body: String) = communicationTool.send_email(to, subject, body)
    fun open_gmail_inbox(tapFirst: Boolean = true) = communicationTool.open_gmail_inbox(tapFirst)
    fun get_recent_calls(n: Int = 5)               = communicationTool.recent_calls(n)
    fun read_sms(from: String = "", count: Int = 5) = communicationTool.read_sms(from, count)

    // ── Alarm & Timer ─────────────────────────────────────────────────────────
    fun set_alarm(hour: Int, minute: Int, label: String = "") = alarmTool.set_alarm(hour, minute, label)
    fun set_timer(minutes: Int, label: String = "")           = alarmTool.set_timer(minutes, label = label)

    // ── App Launcher & Search ─────────────────────────────────────────────────
    fun open_app(appName: String)              = launcherTool.open_app(appName)
    fun search_youtube(query: String)          = launcherTool.search_youtube(query)
    fun app_search(appName: String, query: String) = searchTool.app_search(appName, query)
    fun navigate_maps(destination: String)     = launcherTool.navigate_maps(destination)

    // ── PhoneTool — display, sound, DND, airplane ─────────────────────────────
    fun set_volume(level: Int)              = phoneTool.set_volume(level)
    fun mute_volume()                       = phoneTool.mute_volume()
    fun set_brightness(level: Int)          = phoneTool.set_brightness(level)
    fun set_auto_brightness(on: Boolean)    = phoneTool.set_auto_brightness(on)
    fun set_screen_timeout(seconds: Int)    = phoneTool.set_screen_timeout(seconds)
    fun set_auto_rotate(on: Boolean)        = phoneTool.set_auto_rotate(on)
    fun toggle_dnd(on: Boolean)             = phoneTool.toggle_dnd(on)
    fun take_screenshot()                   = phoneTool.take_screenshot()
    fun toggle_airplane_mode(on: Boolean)   = phoneTool.toggle_airplane_mode(on)

    // ── StorageTool ───────────────────────────────────────────────────────────
    fun get_storage_stats()              = storageTool.get_storage_stats()
    fun clear_all_cache()               = storageTool.clear_all_cache()
    fun clear_app_cache(appName: String) = storageTool.clear_app_cache(appName)
    fun find_large_files(topN: Int = 5)  = storageTool.find_large_files(topN)
    fun smart_clean_downloads()         = storageTool.smart_clean_downloads()
    fun delete_old_downloads()          = storageTool.delete_old_downloads()

    // ── BatteryTool ───────────────────────────────────────────────────────────
    fun get_battery_detail()                  = batteryTool.get_battery_detail()
    fun toggle_battery_saver(on: Boolean)     = batteryTool.toggle_battery_saver(on)
    fun close_background_apps()               = batteryTool.close_background_apps()

    // ── AppManagerTool ────────────────────────────────────────────────────────
    fun force_stop_app(appName: String)    = appManagerTool.force_stop_app(appName)
    fun uninstall_app(appName: String)     = appManagerTool.uninstall_app(appName)
    fun get_app_info(appName: String)      = appManagerTool.get_app_info(appName)
    fun get_data_usage()                   = appManagerTool.get_data_usage()
    fun list_installed_apps()              = appManagerTool.list_installed_apps()

    // ── UiActionTool — open-ended automation ─────────────────────────────────
    fun execute_ui_steps(steps: String)        = uiActionTool.execute_ui_steps(steps)
    fun navigate_settings(target: String)      = uiActionTool.navigate_settings(target)

    // ── CollageTool — home-screen photo collage widget ────────────────────────
    private val collageTool = CollageTool(context)

    /**
     * Builds a photo collage and pushes it to the home-screen widget.
     * CollageTool.makeCollage() is a suspend function; we wrap it in runBlocking
     * here because executeIntent() in ToolDispatcher is already called from a
     * suspend context (via executeAll), but AndroidToolSet methods are plain funs.
     * The coroutine dispatcher inside CollageTool uses Dispatchers.IO so this
     * does NOT block the main thread.
     */
    fun make_collage(year: Int = 0, month: Int = 0, count: Int = 9): String =
        runBlocking { collageTool.makeCollage(year, month, count) }
}
