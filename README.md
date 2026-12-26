# Companion

A local AI companion app for Android. The model runs on the phone, so chats do not need a server.

## Proposed plan

This is a draft. Nothing here is built yet.

### First version
- Chat screen with streaming replies
- Import a GGUF model file from the phone's storage
- On-device inference with llama.cpp
- One editable companion profile (name and personality)
- Chat history stored only on the phone
- No internet permission

### Proposed stack
- Kotlin and Jetpack Compose for the app
- llama.cpp through JNI (Android NDK) for inference
- Room for chat history

### Later ideas
- Long-term memory
- Voice input and spoken replies
- Multiple companions

### Open questions
- Which phone (RAM and chipset) should it run well on? This limits the model size.
- Is Android Studio or a GitHub Actions build preferred for producing the APK?
- Which of the later ideas matter most?

## Status

Core app skeleton (PR #2):
- Chat screen with streaming replies from a placeholder model
- Companion profile: name and a neutral, friendly default personality
- Chat history stored in a local Room database
- No INTERNET permission

The placeholder will be replaced by an on-device llama.cpp model in the next step.

## Build

The APK is built by GitHub Actions (see `.github/workflows/android.yml`). Open the Actions tab, pick the latest run, and download `companion-debug-apk`.
