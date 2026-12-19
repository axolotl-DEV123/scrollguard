# ScrollGuard

Android app (8.0+) that counts swipes and time lost in YouTube Shorts, TikTok, Reels and any other app you pick, and blocks those apps when you hit a daily limit.

## Features

- Swipe counter and time lost, today and for the past hour, day, week, month and year
- Sessions per app; a break of 5 minutes or less continues the session
- Paused videos do not add time; half swipes that snap back are not counted in YouTube
- At the limit, YouTube leaves Shorts with Back and longer videos stay usable; other apps and short-video pages in browsers are sent to the home screen
- On-screen counter: lost time (hh:mm:ss), swipes or both
- Shorts and Reels in Chrome, Brave, Edge, Samsung Internet and Firefox, read from the address bar
- Daily limit by swipes and/or minutes
- Looser limits only take effect the next day
- Strict mode against disabling or uninstalling
- Goals that shrink by a percentage each week
- All data stays on the phone. The app has no internet permission.

## Install

1. Download the APK from the [Releases](../../releases) page and open it.
2. Open ScrollGuard and tap **Enable detection**, then turn ScrollGuard on.
If Android says the app was blocked because it can access sensitive data, install over USB instead: turn on USB debugging and run `adb install` with the APK (Samsung: turn Auto Blocker off first, and back on afterwards).
3. Android 13+: if it says "restricted setting", go to Settings > Apps > ScrollGuard > ⋮ > **Allow restricted settings**, then repeat step 2.

## Limits you should know

- **No ordinary app can be impossible to bypass.** Strict mode closes Settings screens that show ScrollGuard and blocks direct uninstall. With a limit set, it also blocks the apps while automatic date, time or time zone is off. Safe mode, `adb` and a factory reset still get around it.
- Detection reads Android scroll events. It cannot tell every app's short-video feed from its other full-screen lists, so scrolling an Instagram or Facebook home feed can count too.
- App updates can change how they report scrolling, which can change the count.
- In the YouTube app and in browsers, time counts while a short is on screen and playing. In other apps it also stops 3 minutes after the last swipe.
- Pause is detected from sound only. A muted video still counts while paused, and music from another app makes a paused video count.
- Half swipes that snap back are filtered in the YouTube app. Browsers count address changes. TikTok, Instagram and Facebook use a general counter that is untested.
- Tested on a Galaxy S22+ with YouTube, Brave and Chrome. Other apps and browsers are untested.

## Build

Needs JDK 17+ and the Android SDK (platform 34).

```
./gradlew testReleaseUnitTest assembleRelease
```

The APK is written to `app/build/outputs/apk/release/`. It is signed with your local debug key, so an APK built on another machine cannot update it.
