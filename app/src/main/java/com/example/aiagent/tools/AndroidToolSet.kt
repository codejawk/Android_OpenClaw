package com.example.aiagent.tools

import android.content.Context

/**
 * AndroidToolSet — A facade that aggregates modularized tools for the AI agent.
 */
class AndroidToolSet(private val context: Context) {

    private val launcherTool = LauncherTool(context)
    private val systemTool = SystemTool(context)
    private val cameraTool = CameraTool(context)
    private val communicationTool = CommunicationTool(context)
    private val alarmTool = AlarmTool(context)
    private val searchTool = SearchTool(context, launcherTool)

    // ── System Status & Info ──────────────────────────────────────────────────
    fun get_device_info() = systemTool.get_device_info()
    fun open_storage_settings() = systemTool.open_storage_settings()
    fun get_battery_level() = systemTool.get_battery_level()

    // ── Settings Control ──────────────────────────────────────────────────────
    fun toggle_wifi(state: String) = systemTool.toggle_wifi(state)
    fun toggle_bluetooth(state: String) = systemTool.toggle_bluetooth(state)
    fun open_settings() = systemTool.open_settings()
    fun toggle_flashlight(state: String) = systemTool.toggle_flashlight(state)

    // ── Camera ────────────────────────────────────────────────────────────────
    fun open_camera(mode: String = "photo", facing: String = "back", afterSeconds: Int = 0) =
        cameraTool.open_camera(mode, facing, afterSeconds)

    fun record_video(duration: Int = 10, facing: String = "back") =
        cameraTool.record_video(duration, facing)

    // ── Communication ─────────────────────────────────────────────────────────
    fun add_contact(name: String, phone: String) = communicationTool.add_contact(name, phone)
    fun delete_contact(target: String) = communicationTool.delete_contact(target)
    fun make_call(target: String) = communicationTool.make_call(target)
    fun send_sms(phone: String, message: String) = communicationTool.send_sms(phone, message)
    fun send_whatsapp(recipient: String, message: String) = communicationTool.send_whatsapp(recipient, message)
    fun whatsapp_call(recipient: String) = communicationTool.whatsapp_call(recipient, isVideo = false)
    fun whatsapp_video_call(recipient: String) = communicationTool.whatsapp_call(recipient, isVideo = true)
    fun send_email(to: String, subject: String, body: String) = communicationTool.send_email(to, subject, body)

    // ── Alarm ─────────────────────────────────────────────────────────────────
    fun set_alarm(hour: Int, minute: Int, label: String = "") = alarmTool.set_alarm(hour, minute, label)

    // ── App Launcher & Search ─────────────────────────────────────────────────
    fun open_app(appName: String) = launcherTool.open_app(appName)
    fun search_youtube(query: String) = launcherTool.search_youtube(query)
    fun app_search(appName: String, query: String) = searchTool.app_search(appName, query)
}
