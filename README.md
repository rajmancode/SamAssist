# SamAssist

A personal Android voice assistant that listens in the background, reads what is on your screen, and controls your phone with spoken commands. It has **no LLM and no cloud calls**: speech is recognised offline with [Vosk](https://alphacephei.com/vosk/) and commands are matched with simple rules. *A RajmanTech app.*

## Build and run

1. Open the `SamAssist` folder in Android Studio and let Gradle sync. The first build downloads the offline speech model (about 40 MB) from alphacephei.com. (The Gradle wrapper isn't included; Android Studio uses its own Gradle if you choose that when prompted.)
2. Connect a real Android phone (8.0 or newer) with USB debugging on, then press Run. Emulators handle microphone input poorly.
3. To get an APK file: **Build > Build Bundle(s) / APK(s) > Build APK(s)**.

## First-time setup on the phone

1. Tap **Enable accessibility service** and switch on **SamAssist**.
   - On Android 13+, a sideloaded app is blocked from this at first. Tap **Can't turn it on? Open app info**, open the three-dot menu, choose **Allow restricted settings**, then try again.
2. Tap **Start listening** and allow the microphone (and notifications).
3. For offline recognition, download your language in the Google app's offline speech settings. Without it, recognition may use the network.

## Commands

Always start with "Sam" (or "Hey Sam"). Say "Sam, help" to hear the list.

| Say | Does |
| --- | --- |
| Sam, open YouTube | Launches the best-matching installed app |
| Sam, tap Search | Taps the element whose text or description best matches |
| Sam, show numbers → Sam, tap 3 | Numbers every tappable thing, then taps the one you name |
| Sam, play / pause / next / previous | Controls whatever is playing; "play" presses a visible Play button first |
| Sam, play funny cats on YouTube | Opens YouTube search results (Spotify and YouTube Music start playing) |
| Sam, volume up / volume down / mute | Media volume |
| Sam, swipe up / down / left / right | Swipes like a finger (next Short, next photo, ...) |
| Sam, scroll down / scroll up | Scrolls the screen |
| Sam, go back / go home / recent apps | Back, home, recents |
| Sam, notifications / quick settings | Pulls down the shade |
| Sam, search for the weather | Web search |
| Sam, flashlight on / off | Torch |
| Sam, set a timer for 5 minutes | Starts a timer in the Clock app |
| Sam, what time is it / what's the date / battery | Says it |
| Sam, take a screenshot / lock screen | Android 9+ |
| Sam, read screen | Reads the visible text aloud (first 2000 characters) |
| Sam, type hello there | Types into the focused text box |
| Sam, stop | Stops talking, or pauses playback |
| Sam, stop listening | Stops the service |

## How it fits together

- `SamAccessibilityService` reads the screen and performs taps, scrolls, typing and global actions.
- `VoiceService` is the foreground service that listens, parses and speaks.
- `VoskListener` does continuous offline recognition. If it can't start, `VoiceService` falls back to Android's `SpeechRecognizer` (which restarts after every phrase and beeps; `BeepSilencer` mutes that briefly).
- `ScreenMatcher` picks the on-screen element closest to what was said.
- `PhoneActions` handles media keys, volume, the torch, timers and searches.
- `CommandParser` turns text into a `Command`. Rules only, so it's easy to extend.
- `AppLauncher` finds an installed app by its spoken name.
- `Speaker` wraps Android's offline text-to-speech, preferring a male voice; the setup screen has a voice picker, speed and pitch.
- `MainActivity` is the setup screen.

## Known limitations

- The microphone stays open while listening, so Android shows its green microphone dot the whole time.
- The offline model is a small general English one. Unusual app names can be misheard; "show numbers" always works.
- YouTube can't be told to auto-play a search, so "play X on YouTube" opens the results.
- It stops listening while it speaks, so you can't interrupt a long "read screen". Say "Sam, go home" after it finishes, or press Stop in the notification.
- Password fields are skipped when reading the screen, but everything else visible is read aloud. Be careful in public.
- Banking and some other apps block accessibility services from reading or tapping.
- Google Play restricts non-accessibility uses of the accessibility API, so treat this as a personal sideloaded app.

## Next steps

1. **Wake word:** use Porcupine instead of requiring "Sam" in every sentence.
2. **Local LLM:** the `Command.Unknown` branch in `VoiceService.execute` is the hook. Send the spoken text plus `readScreen()` output to an on-device model (MediaPipe LLM Inference, llama.cpp) and have it return one of the existing commands.
