Phone - fake call app (Android Studio / GitHub project)

BUILD THE APK (GitHub)
Upload everything in this folder to the repo (same file names overwrite the old ones),
keep .github/workflows/build.yml, then open Actions and download Phone-debug-apk.

FIRST RUN ON THE PHONE
1. Allow Camera, Microphone and Notifications when asked.
2. Settings tab > Shortcut > Accessibility service > tap, then turn "Phone" ON.
3. Settings tab > Display over other apps > allow (lets the call screen appear on top of other apps).
4. Settings tab > Full-screen notifications > allow (Android 14).
5. Settings tab > Keep running > allow background activity.
   Huawei: also Settings > Battery > App launch > Phone > manage manually, allow all three.

SHORTCUT
System shortcut: Settings > Accessibility features > Accessibility shortcut, choose "Phone - start call".
Then hold both volume buttons for 3 seconds to start the call.

Volume-button shortcut (in-app): Screen off, press the chosen volume button the chosen number of times quickly.
The phone gives one short buzz when the shortcut is recognised, then the call
arrives after the Delay set in the app.

CALL BUTTON
Press Call; you can leave the app or turn the screen off. After the delay the phone wakes
up and rings. Press a volume button while it rings to silence the ringer.

The app UI is app/src/main/assets/index.html (same page as the web test version).

THEMES
Settings > Call screen > Theme: Huawei or Samsung (Xiaomi can be added later).

INCOMING CALL WHILE YOU USE THE PHONE
When the delay ends and another app is open, a call banner (in the chosen theme) appears on top and the
phone rings and vibrates. Answer opens the call screen already answered. This needs
"Display over other apps" to be allowed; without it a normal call notification with Answer/Decline is used.
Samsung/others: also set Battery > Unrestricted and allow "Appear on top" for the app.
