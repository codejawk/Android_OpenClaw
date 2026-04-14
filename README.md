# Android AI Agent — LiteRT-LM + Stage-Based Domain Architecture

A standalone Android app that acts as a natural language device controller. Type a command → an on-device LLM (FunctionGemma 1B, running via LiteRT-LM) interprets the intent → selects the correct tool → executes the Android system action via Intents and Accessibility Services. **No internet required for inference.**

---

## 🏗 Architecture: Stage-Based Domain Routing

The app uses a hybrid "Routing/Classification" model to ensure maximum stability and speed on small models like Gemma 1B.

### 1. Hybrid Fast-Path (Keyword Router)
Before calling the LLM, the `ToolDispatcher` checks for high-frequency keywords. This provides sub-millisecond response times for common tasks and 100% reliability.

### 2. Domain Experts (Modular Prompts)
Instead of one massive system prompt, the request is routed to a specialized **Domain Expert** (Camera, System, Flashlight, Contacts). Each expert has its own minimal prompt, reducing token usage and improving tool-calling accuracy.

### 3. Intelligence Fallback (LLM Classifier)
If keywords fail, a `DomainClassifier` (running Gemma 1B) determines the intent and routes it to the correct domain.

---

## 🚀 Example Walkthrough

**Command:** *"Open YouTube and search for US Iran war"*

### Execution Flow:
1.  **ToolDispatcher:** Receives the input. Detects keywords `youtube` and `search`.
2.  **Routing:** Immediately routes to `SystemDomain`.
3.  **Cleaning:** `SystemDomain` strips joiner words.
    - Input: `"Open YouTube and search for US Iran war"`
    - Processed Query: `"US Iran war"` (Logic removes "Open YouTube", "search for", and the leading "and").
4.  **Execution:** Calls `toolSet.search_youtube("US Iran war")`.
5.  **Intent:** Fires an Android Intent to `vnd.youtube://www.youtube.com/results?search_query=US+Iran+war`.

---

## 💻 Code Implementation

### ToolDispatcher (The Brain)
```kotlin
// Routes requests based on keywords (Fast-Path) or LLM Classification
if (lower.contains("open") || lower.contains("youtube") || lower.contains("search")) {
    return SystemDomain(conversation, toolSet).handle(userInput)
}

// Fallback to LLM if no keywords match
val domain = classifier.classify(userInput)
return when (domain) {
    Domain.CAMERA -> CameraDomain(conversation, toolSet).handle(userInput)
    // ...
}
```

### SystemDomain (The Specialist)
```kotlin
// Cleaning logic for search queries
if (lower.contains("youtube") && lower.contains("search")) {
    var query = userInput
        .replace("open youtube", "", true)
        .replace("search for", "", true)
        .trim()
    
    if (query.lowercase().startsWith("and ")) {
        query = query.substring(4).trim()
    }
    return toolSet.search_youtube(query)
}
```

---

## ✨ Key Features & Tools

| Domain | Tools | Features |
|---|---|---|
| **Camera** | `open_camera`, `record_video` | Supports `facing="front/back"` and `ensureVideoMode()` automation via Accessibility. |
| **System** | `open_app`, `search_youtube` | Universal app opener (iterates all installed apps); Query cleaning. |
| **Utilities** | `flashlight`, `volume`, `brightness` | Direct hardware/setting control. |
| **Communication** | `call`, `send_sms`, `add_contact` | Pre-filled Intents for user confirmation. |

---

## 🛠 Setup & Installation

### 1. Download the Model
Download `mobile-actions_q8_ekv1024.litertlm` from HuggingFace and push it to:
`/sdcard/Android/data/com.example.aiagent/files/models/`

### 2. Build
```bash
./gradlew assembleDebug
./gradlew installDebug
```

### 3. Enable Accessibility
For advanced camera automation (mode switching/lens toggling), enable the **AI Agent Accessibility Service** in Android Settings.

---

## Project Structure
- `LiteRtEngine.kt`: Manages the LiteRT-LM lifecycle and GPU acceleration.
- `ToolDispatcher.kt`: The main entry point for command routing.
- `domains/`: Contains specialized logic for Camera, System, Contacts, etc.
- `tools/AndroidToolSet.kt`: The physical implementation of system actions.
- `AIAgentAccessibilityService.kt`: Handles UI interactions for complex automations.
