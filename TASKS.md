# AI Agent — Feature Log

All implemented tools and features. Each entry shows the voice/text command you say, what happens, and any setup required.

---

## ✅ Communication Tools

### 📞 Make a Phone Call
**Say:** `"call Mom"`, `"call 9876543210"`, `"call Ahmed"`
Looks up the contact name → opens the dialer or directly calls.
**Permission required:** Call Phone

### 💬 Send WhatsApp Message
**Say:** `"send whatsapp to Farhan saying happy birthday"`, `"whatsapp Mom hello"`
Opens WhatsApp home → searches the contact → opens chat → types and sends the message.
**Permission required:** Accessibility service must be enabled

### 📞 WhatsApp Voice Call
**Say:** `"whatsapp call Gori new"`, `"voice call Farhan on whatsapp"`
Opens WhatsApp home → searches contact → opens chat → taps the voice call button.
Uses vision AI with coordinate caching for reliable button detection.

### 📹 WhatsApp Video Call
**Say:** `"video call Mom on whatsapp"`, `"whatsapp video call Ahmed"`
Same as voice call but taps the video call button.

### ✉️ Send SMS
**Say:** `"send sms to 9876543210 I am on my way"`, `"text Mom I'll be late"`
Opens the default SMS app with the message pre-filled.

### 📧 Send Email
**Say:** `"email john@gmail.com subject Meeting body See you at 3pm"`
Opens default email client with To, Subject, and Body pre-filled.

### 📬 Open Gmail Inbox
**Say:** `"open gmail"`, `"read my latest email"`, `"check inbox"`
Opens Gmail and automatically taps the most recent email.

### 📞 Recent Call Log  *(NEW)*
**Say:** `"show recent calls"`, `"last 10 calls"`, `"call history"`
Reads the call log and displays the last N calls with direction (incoming/outgoing/missed), contact name, time, and duration.
**Permission required:** Read Call Log

### 💬 Read SMS Messages  *(NEW)*
**Say:** `"read sms from Mom"`, `"check messages from Farhan"`, `"show recent messages"`
Reads the SMS inbox. Can filter by contact name or show general inbox. Displays sender, time, and message preview.
**Permission required:** Read SMS

### 👤 Add Contact
**Say:** `"add contact John 9876543210"`, `"save contact Ahmed 98765"`
Creates a new contact with the given name and phone number.

### 🗑️ Delete Contact
**Say:** `"delete contact John"`, `"remove Ahmed from contacts"`
Finds and deletes the contact by name.

---

## ✅ Maps & Navigation  *(NEW)*

### 🗺️ Navigate to Location
**Say:** `"navigate to Connaught Place"`, `"directions to nearest hospital"`, `"open maps for India Gate"`, `"take me to Dubai Mall"`
Opens Google Maps and searches the destination. Supports any address, landmark, or coordinates. Falls back to browser Maps if the app isn't installed.

---

## ✅ Alarm & Timer Tools

### ⏰ Set Alarm
**Say:** `"set alarm 7:30"`, `"alarm at 6 AM"`, `"wake me at 8:30 PM"`
Opens the Clock app and creates an alarm at the specified time.

### ⏱️ Set Countdown Timer  *(NEW)*
**Say:** `"set timer 5 minutes"`, `"10 minute timer"`, `"timer 30 seconds"`, `"5 min timer for pasta"`
Opens the Clock app with a countdown timer pre-filled. Optional label is shown in Clock.
**Examples:** `"5 minute timer"` → 5:00 countdown · `"timer for 10 minutes for noodles"` → shows "noodles" label in Clock

---

## ✅ Maps & Navigation  *(NEW)*

### 🗺️ Navigate to Location
**Say:** `"navigate to Connaught Place"`, `"directions to nearest hospital"`, `"open maps for India Gate"`
Opens Google Maps and searches the destination. Supports addresses, landmarks, and coordinates.

---

## ✅ Camera Tools

### 📷 Take Photo
**Say:** `"take a photo"`, `"take selfie"`, `"front camera photo"`, `"take photo from back camera"`
Opens the camera app in photo mode with the correct lens selected. Never calls open(camera) separately.

### 🎥 Record Video
**Say:** `"record 10 second video"`, `"video from front camera"`, `"record a 30 sec video"`
Opens camera in video mode and optionally auto-starts recording for the specified duration.

---

## ✅ System Info Tools

### 🔋 Battery Level
**Say:** `"battery"`, `"how much battery"`, `"check battery"`
Returns current battery percentage, charging status, and temperature.

### 🔋 Battery Detail Report
**Say:** `"battery detail"`, `"show full battery info"`
Returns a detailed report: charge level, voltage, temperature, health, technology, and charge type.

### 📱 Device Info
**Say:** `"device info"`, `"phone info"`, `"what phone is this"`
Returns manufacturer, model, Android version, and build info.

### 💾 Storage Stats
**Say:** `"storage"`, `"how much space left"`, `"storage info"`
Shows total and free storage for internal and external storage.

---

## ✅ Settings & Connectivity

### 📶 WiFi Toggle
**Say:** `"turn on wifi"`, `"turn off wifi"`, `"enable wifi"`
Toggles WiFi on or off.

### 🔵 Bluetooth Toggle
**Say:** `"turn on bluetooth"`, `"disable bluetooth"`
Toggles Bluetooth on or off.

### ✈️ Airplane Mode
**Say:** `"airplane mode on"`, `"turn off airplane mode"`
Toggles airplane mode.

### 🔦 Flashlight
**Say:** `"flashlight on"`, `"turn off torch"`, `"toggle flashlight"`
Toggles the camera flash as a torch.

### ⚙️ Open Settings
**Say:** `"open settings"`, `"go to settings"`
Opens Android Settings.

---

## ✅ Display & Sound

### 🔊 Volume Control
**Say:** `"set volume 70"`, `"volume 50 percent"`, `"volume up"`, `"volume 0"`
Sets media volume to the specified percentage (0–100).

### 🔇 Mute
**Say:** `"mute"`, `"silence phone"`, `"mute the volume"`
Sets media/ring volume to zero.

### ☀️ Brightness
**Say:** `"brightness 80"`, `"dim screen to 20 percent"`, `"increase brightness"`
Sets screen brightness to the specified percentage.
**Permission required:** Modify System Settings (grant from onboarding screen)

### 🌙 Auto Brightness
**Say:** `"enable auto brightness"`, `"turn off auto brightness"`
Toggles adaptive/automatic brightness.

### ⏲️ Screen Timeout
**Say:** `"screen timeout 60 seconds"`, `"keep screen on for 5 minutes"`, `"timeout 30"`
Sets how long the screen stays on before sleeping.

### 🔄 Auto Rotate
**Say:** `"enable auto rotate"`, `"lock screen rotation"`, `"turn off rotate"`
Toggles screen auto-rotation.

### 🔕 Do Not Disturb
**Say:** `"turn on dnd"`, `"do not disturb on"`, `"disable dnd"`, `"I'm going into a meeting"`
Toggles Do Not Disturb mode.
**Permission required:** Notification Policy Access (grant from onboarding screen)

### 📸 Screenshot
**Say:** `"take screenshot"`, `"screenshot"`, `"capture screen"`
Captures the screen and saves to Gallery.
**Requirement:** Accessibility service must have canTakeScreenshot=true capability

---

## ✅ Battery Management

### 🔋 Battery Saver
**Say:** `"enable battery saver"`, `"save battery"`, `"turn off power saving"`
Toggles Android Battery Saver mode.

### 💀 Close Background Apps
**Say:** `"close background apps"`, `"kill all apps"`, `"free RAM"`, `"clear recent apps"`
Closes all background applications to free memory.

---

## ✅ Storage Management

### 🧹 Clear All Cache
**Say:** `"clear cache"`, `"clean all app cache"`, `"clear cached data"`
Clears cached data for all installed apps.

### 🗑️ Clear App Cache
**Say:** `"clear Instagram cache"`, `"clear cache for WhatsApp"`
Navigates to the specific app's Settings and clears its cache.

### 📂 Find Large Files
**Say:** `"find large files"`, `"show 10 biggest files"`, `"what's taking up space"`
Lists the largest files on device storage.

### 📊 Analyze Downloads
**Say:** `"check downloads"`, `"analyze downloads"`, `"what's in my downloads"`
Reports on files in the Downloads folder — counts, sizes, duplicates, old files. Never deletes.

### 🧽 Smart Clean Downloads
**Say:** `"clean my downloads"`, `"organize downloads"`
Analyzes and removes obviously safe-to-delete files (duplicates, APKs, old zips).

### 🗑️ Delete Old Downloads
**Say:** `"delete old downloads"`, `"remove downloads older than 30 days"`
Removes downloads not accessed in over 30 days.

---

## ✅ App Management

### ⛔ Force Stop App
**Say:** `"force stop Instagram"`, `"kill WhatsApp"`, `"stop Zepto"`
Force-stops the named app immediately.

### 🗑️ Uninstall App
**Say:** `"uninstall TikTok"`, `"remove Snapchat"`, `"delete the Instagram app"`
Opens the system uninstall dialog for the named app.

### ℹ️ App Info
**Say:** `"app info Instagram"`, `"show Zepto app details"`, `"info for WhatsApp"`
Opens the App Info screen for the named app in Settings.

### 📊 Data Usage
**Say:** `"data usage"`, `"show data consumption"`, `"which apps use most data"`
Shows mobile data usage report by app.
**Permission required:** Usage Access (grant from onboarding screen)

### 📋 List Installed Apps
**Say:** `"list apps"`, `"show all installed apps"`, `"what apps do I have"`
Returns a list of all installed non-system apps.

---

## ✅ Search & Launch

### 🔍 App Search
**Say:** `"search milk on Zepto"`, `"find iPhone on Flipkart"`, `"search Nike shoes on Amazon"`
Opens the target app and searches for the query using accessibility automation or deep links.

### ▶️ YouTube Search
**Say:** `"youtube cats"`, `"search tutorials on YouTube"`, `"play jazz music on youtube"`
Opens YouTube with the search query.

### 📱 Open App
**Say:** `"open Instagram"`, `"launch Spotify"`, `"open camera"`, `"start Telegram"`
Launches the named app by its package name.

---

## ✅ UI Automation (Advanced)

### 🤖 UI Steps
**Say:** `"open settings and go to about phone"`, `"ui_steps: open calculator and type 5+5"`
Executes a series of UI interactions described in plain language.

### ⚙️ Navigate Settings
**Say:** `"open developer options"`, `"go to battery optimization in settings"`, `"navigate to language settings"`
Navigates through the Android Settings tree to a specific target screen.

---

## ✅ Photo Collage Widget  *(NEW)*

A live photo collage that sits on your home screen as a dashboard. Say a command and the widget instantly refreshes with your chosen photos.

### 🖼️ Random Collage
**Say:** `"random collage"`, `"make a collage"`, `"collage of my photos"`
Picks 9 random photos from your entire gallery and displays them as a 3×3 grid on the home screen widget.

### 📅 Collage by Year
**Say:** `"collage from 2025"`, `"make a collage of my 2024 photos"`
Picks 9 random photos taken in that specific year.

### 🗓️ Collage by Month
**Say:** `"collage from June 2024"`, `"make a collage of my photos from December 2023"`
Picks 9 random photos taken in that exact month and year.

### 🔄 Refresh Button
The widget has a **↻** button in the bottom-right corner. Tap it to generate a fresh set of random photos using the same filter as the last command — no need to speak again.

### How to add the widget to your home screen
1. Long-press on an empty area of the home screen
2. Tap **Widgets**
3. Find **AI Agent** in the list
4. Drag **AI Agent Collage** onto the home screen
5. Resize it to any size you like (3×3 cells recommended)

### How it works
```
You say "collage from June 2024"
        ↓
LLM → collage(year:2024, month:6, n:9)
        ↓
MediaStore query → 9 random photos from June 2024
        ↓
CollageEngine → Canvas draws center-cropped 3×3 grid (720×720px)
        ↓
Saved as JPEG → served to widget via ContentProvider
        ↓
Widget ImageView updates instantly on home screen
```

### Collage layouts (auto-selected by photo count)
| Photos | Layout |
|---|---|
| 1 | Full frame |
| 2 | Side by side |
| 3 | Large top + two small bottom |
| 4 | 2×2 grid |
| 6 | 2×3 grid |
| 9 | 3×3 grid |

**Permission required:** Read Media Images (granted at first launch)

---

## ✅ Situation Intelligence

The AI automatically chains multiple tools for complex situations:

| You say | What happens |
|---|---|
| `"I'm going to bed"` | mute() + dnd(on) + brightness(20) + screen_timeout(30) |
| `"save battery / low battery"` | close_bg_apps() + battery_saver(on) + brightness(30) |
| `"going into a meeting"` | dnd(on) + mute() |
| `"night mode"` | mute() + dnd(on) + brightness(20) + screen_timeout(30) |

---

## 🔧 Setup & Permissions

Open the **AI Agent** app → tap **Grant Permissions** to enable:

| Permission | Used for |
|---|---|
| Accessibility service | WhatsApp automation, UI tapping, cache clearing |
| Call Phone | Direct calls |
| Read/Write Contacts | Look up names, save/delete contacts |
| Read Call Log | recent_calls() tool |
| Read SMS | read_sms() tool |
| Send SMS | Sending text messages |
| Camera | Taking photos and videos |
| Modify System Settings | Brightness, screen timeout, rotation |
| Do Not Disturb Access | DND toggle |
| Usage Access | Data usage reports |
| All Files Access | Downloads analysis and large file search |
