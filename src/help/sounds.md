# Sounds
- [Sound Library](#sound-library)
- [Default Sounds, Volume & Ramp-Up](#default-sounds-volume-ramp-up)
- [Choosing a Sound for One Alert](#choosing-a-sound-for-one-alert)
- [New Mail Sound per Inbox](#new-mail-sound-per-inbox)
- [Phone Ringtones](#phone-ringtones)
- [Where Sounds Play](#where-sounds-play)

CWOC keeps one library of sounds that you can use anywhere it plays a sound: alarms, timers, reminders and notifications, and new email. It works the same on desktop web, mobile web, and the [Android app](/frontend/html/help.html#install-app).

## Sound Library
Open [Settings → Sounds](/frontend/html/settings.html#sounds) (General tab). The library lists every sound with a ▶ preview button:

- **Built-in** sounds — Classic Alarm, Classic Timer, and Chime. They're always there and can't be renamed or deleted.
- **Uploaded** sounds — your own files. Click **Upload sound**, pick an audio file (mp3, ogg, oga, wav, m4a, aac, opus, or flac, up to 3 MB), and give it a name. You can rename or delete any uploaded sound.
- **📱 Phone ringtones** — ringtones picked on the Android app (see [Phone Ringtones](#phone-ringtones)).

You can also add a sound from any sound picker: choose **Upload new…** at the bottom of the list, and the new sound is selected right away.

Deleting a sound is safe: anything that used it plays its default sound instead.

## Default Sounds, Volume & Ramp-Up
[Settings → Sounds](/frontend/html/settings.html#sounds) has a default for each kind of sound:

| Kind | Default | Plays |
|---|---|---|
| Alarms | Classic Alarm | Loops until dismissed or snoozed |
| Timers | Classic Timer | Loops until dismissed |
| Reminders & notifications | Chime | Once |
| Email | Chime | Once per mail check that brings new mail |

Each kind has a **volume** slider (0–100 %). Alarms and timers also have **ramp-up**: Off, 5 s, 10 s, 30 s, 1 min, 2 min, or 5 min. With ramp-up on, the sound starts silent and rises to the chosen volume over that time. Preview uses the volume and ramp-up you've set.

## Choosing a Sound for One Alert
Every alarm, timer, and notification has its own 🔊 button, so each one can use a different sound. The button is **greyed out** while the alert uses the default sound and **colored** once it has its own. Click it to show the sound picker (with ▶ preview); click it again to hide it. "Default (…)" follows the default in [Settings → Sounds](/frontend/html/settings.html#sounds); pick any library sound to override it for that one alert. The 🔊 button appears in:

- The [Chit Editor](/editor) Alerts zone — alarms, timers, and notifications (see [Alerts Zone](/frontend/html/help.html#editor)).
- The [Independent Alerts Board](/frontend/html/help.html#editor) — alarm and timer cards.
- The Quick Alert modal (`!` hotkey) — alarm, timer, and reminder forms.

Volume and ramp-up always come from the kind's default settings.

## New Mail Sound per Inbox
Each email account has its own **New mail sound**. Set it when editing the account in [Settings → Email](/frontend/html/settings.html#email). "Default (…)" uses the Email default. When a mail check brings new mail to several inboxes, each inbox's sound plays once. On web, only one open tab plays it.

## Phone Ringtones
On the Android app, sound pickers and [Settings → Sounds](/frontend/html/settings.html#sounds) have **Add phone ringtone…**, which opens the phone's ringtone picker. The ringtone joins the library and can be used like any other sound. Phone ringtones only play on the phone: on web, anything set to a phone ringtone plays the kind's default instead (and if the default is a phone ringtone, the built-in sound).

## Where Sounds Play
- **Web and mobile web** play sounds in the browser. Mobile browsers only allow sound after you've touched the page once.
- **The Android app** plays the sound itself, at alarm volume for alarms and timers. Sounds are downloaded to the phone, so alarms ring offline. A looping alarm or timer shows a "Ringing" notification with **Stop**. Dismissing, snoozing, swiping the notification away, or opening the alert stops the sound, and so does dismissing it on web or another device. Ringing stops by itself after 5 minutes.

Before the sound library, the app used the phone's default alarm and notification tones. It now plays the CWOC sounds you choose. To keep a phone tone, add it with **Add phone ringtone…** and pick it as the default.
