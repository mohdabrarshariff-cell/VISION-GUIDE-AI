VISIONGUIDE AI - MINI PROJECT CAMERA BUILD

This is an upgraded Android Studio project based on the VisionGuide AI starter.

ADDED IN THIS BUILD
- Camera permission and live rear-camera preview using CameraX.
- Continuous on-device image labelling using the bundled ML Kit Image Labeling model.
- Spoken alerts for labels recognised with confidence >= 0.65.
- Object Detection, Person Detection and Obstacle Alerts dashboard buttons open the live camera screen.
- Pause alerts and Stop camera controls.

IMPORTANT LIMITATIONS
- This is a prototype, not a certified mobility aid. Never rely on it instead of a white cane, guide dog or mobility training.
- ML Kit image labels are general scene labels. Person and wall labels may be missed or incorrect; wall detection is experimental.
- This implementation does NOT measure obstacle distance, detect every obstacle, guarantee collision warnings, or provide safe autonomous navigation.
- The image labelling model can vary by device and lighting. Test in controlled, safe conditions.
- Voice assistant supports the camera-launch commands listed above, but it is not a continuously listening wake-word assistant. OCR, navigation, currency recognition and emergency contact features are not implemented yet; their dashboard buttons are placeholders.

OPENING THE PROJECT
1. Extract this ZIP.
2. In Android Studio choose Open and select the VisionGuideAI folder containing settings.gradle.kts.
3. Wait for Gradle Sync and dependency downloads.
4. Connect an Android phone with USB debugging enabled, or use an emulator (camera support varies).
5. Run the app. Grant microphone and camera permissions when asked.
6. The app speaks a greeting and starts one voice-listening session after microphone permission is granted. Say “Open camera”, “Start detecting obstacles”, “Detect people” or “Detect objects” to open live camera analysis. You can also tap the Object detection, Person detection or Obstacle alerts buttons.
7. Speech recognition currently listens for one command at a time; after a command, tap the voice button to listen again. Continuous hands-free re-listening is not implemented yet.

DEPENDENCIES
- CameraX 1.4.2
- Google ML Kit Image Labeling 17.0.9 (bundled on-device model)
- AndroidX Activity/Core

Build has not been compiled or physically tested in this environment. Android Studio may reveal dependency, SDK or device-specific issues that must be fixed before demonstration.

=== Hands-free "Hey VisionGuide AI" mode (added) ===
- WakeWordService runs in the background (microphone foreground service) and listens for "Hey VisionGuide AI".
- When heard, it opens the app; the assistant says "Yes, I am listening" and keeps listening with no taps.
- Commands: open camera, detect objects, detect people, obstacle alerts, help, goodbye (sleep), disable wake word.
- On the camera screen: pause, resume, stop.
- One-time setup by a sighted helper: allow Microphone, Notifications, and "Display over other apps".
- Limits: uses Android's built-in speech recognizer (battery use, accuracy and system beeps vary by phone);
  does not restart automatically after a phone reboot - open the app once. Prototype only, not tested on a device.

=== Integrated features (added) ===
- Read text (OCR): on-device ML Kit text recognition; says "read text" -> camera reads printed text aloud.
- Currency (EXPERIMENTAL): reads printed numerals and announces a possible denomination (1-2000). Not reliable; always verify.
- Navigation: say "navigate to <place>" -> opens Google Maps walking directions.
- Emergency: say "emergency" -> calls the saved contact. A sighted helper long-presses the Emergency button once to save the number.
- Reboot: BootReceiver restarts the wake word where Android allows it (Android 13 and older). On Android 14+, open the app once
  after a reboot, or say "Hey Google, open VisionGuide AI".

=== How to get the APK ===
A) Android Studio: File > Open this folder, let Gradle sync (accept "create Gradle wrapper" if asked),
   then Build > Build Bundle(s)/APK(s) > Build APK(s). The file is app/build/outputs/apk/debug/app-debug.apk.
B) No Android Studio: put this folder in a GitHub repository and push. The "Build APK" workflow in
   .github/workflows builds it and you download "VisionGuideAI-debug-apk" from the Actions tab.
Install the APK on a phone (allow "install unknown apps"), then open the app once to grant permissions.


=== Version 2 (accuracy and friendliness upgrade) ===
New files: Config.kt (all tunable thresholds), Speaker.kt (less talking: REPLY / ALERT / INFO),
Assistant.kt (friendly offline small talk), FrameUtils.kt, Processors.kt (Walking guide, Find objects, Read text, Rupee notes).
- Walking guide: wall/obstacle zones (left / centre / right) + ML Kit object boxes + face detection for people with distance.
  Says short things like "Wall ahead. Keep left." and vibrates. Silent when the path is clear.
- Find objects: detects objects, names each one from its crop, and says where it is ("Chair, on your left").
- Rupee notes: reads numerals + English/Hindi words over several frames, with a weak colour hint, and only answers when sure.
- Voice: "talk less" / "talk more", "repeat", friendly chat (name, time, date, battery, jokes). A short beep means "your turn".
- Tuning: edit numbers in Config.kt, rebuild, retest. Test notes in good light, 20-30 cm away, flat.

=== Version 3 ===
- Bright interface (light background, pastel tiles, blue-cyan hero card).
- Settings screen (gear button or say "open settings"): your name, emergency number, nicknames for calling
  (friend = Rahul Kumar), speaking speed, wake word on/off, talk-less mode, permission shortcuts.
- Voice: "open Instagram" (any installed app), "call Rahul", "call my friend" (uses nicknames), "who called me", "missed calls".
- Needs contacts / call / call-log permission: allow in Settings or when the app asks.

=== Version 4: colour palette ===
Primary #155EEF, background #FFFFFF, secondary background #F1F5F9, headings #172B4D, text #475569,
success #0F9D83, warning #F59E0B, danger #DC2626. All defined in res/values/colors.xml.
Walking-guide text is colour-coded: red = stop / keep left or right, amber = person or caution, green = path clear.
New "Start Detection" button on the home screen opens the walking guide.
