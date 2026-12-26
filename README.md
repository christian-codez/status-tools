# Status Tools

An Android app with two jobs:

- **Split a long video** into clips that fit WhatsApp's status length limit (30, 60 or 90 seconds), then hand them to WhatsApp in order.
- **Save statuses** you have already viewed in WhatsApp to your gallery.

Works on Android 10 and newer. The app asks for no storage permission and has no internet access. It can read one folder, the WhatsApp statuses folder, and only after you pick it in Android's folder picker.

## Getting the app onto your phone

Every push to the `main` branch builds the app on GitHub:

1. Open the repository's **Releases** page on your phone.
2. Download `StatusTools.apk` from the newest release and open it.
3. Android asks you to allow installs from your browser the first time. Allow it, then install.

Play Protect may warn that it doesn't recognise the developer. That is expected for an app you built yourself.

## How the splitter cuts

Clips are cut without re-encoding, so splitting takes seconds and loses no quality. A clip can only start on one of the video's key frames, so each clip is the chosen length or a little shorter. If a video has no key frame within the limit, that clip runs longer and the app says so.

## Where things are saved

- Clips: gallery, `Movies/Status Tools`
- Saved statuses: gallery, `Movies/Status Tools` and `Pictures/Status Tools`

## Building it yourself

With Android Studio, open this folder and press Run. From a terminal with the Android SDK and Gradle 8.9 or newer installed: `gradle assembleDebug`.

`signing/debug.keystore` is a throwaway key kept in the repository so that each build can be installed over the last one. Don't use it for an app you publish to a store.
