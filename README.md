# iloadroid

Android tool focused on root, based on the original [iloader](https://github.com/nab138/iloader) source. This is the first slice: a Material 3 Expressive UI shell, built with Gradle (Kotlin + Jetpack Compose).

## What's here

- Title (`iloadroid`) at the top, with a small grey subtitle ("Based on iloader")
- A **sign in** card (Apple ID / password, matching iloader's own sign-in step)
- An **installation** section below it (device status, root-grant action, IPA picker, install button)
- A plain, neutral Material 3 Expressive theme: flat grey/black surfaces, a single quiet accent color, no gradients, no neon

Root access, device detection (via `libsu`, already added as a dependency) and the actual install flow are not wired up yet — those buttons are in place but inert, ready for the next layer.

## Building

Standard Android Gradle project:

```
./gradlew assembleDebug
```

Requires the Android SDK (compileSdk 36) and JDK 17+. No `gradlew`/wrapper jar is checked in yet — run `gradle wrapper` once locally with a Gradle 8.11+ install, or open directly in Android Studio, which will offer to do it for you.

## Structure

```
app/src/main/java/com/classityreal/iloadroid/
├── IloadroidApp.kt        # Application class (root/session setup hooks in here later)
├── MainActivity.kt
└── ui/
    ├── HomeScreen.kt      # title, sign-in card, installation section
    └── theme/             # Color.kt, Theme.kt, Type.kt — the Expressive theme
```
