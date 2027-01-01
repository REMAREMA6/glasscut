# GlassCut

An open-source Android video editor with a black and white glass design.
The goal and the feature checklist are in [issue #1](../../issues/1).

## What works

See the ticked boxes in issue #1. A box is ticked only after an emulator test proves it.

## Build and test

GitHub Actions builds the APK, runs the unit tests, then taps through the app on an
Android 14 emulator. Each run keeps screenshots and the exported video as `evidence`.
The tested APK from `main` is on the Releases page.

Built with Kotlin, Jetpack Compose, AndroidX Media3 and Haze.
