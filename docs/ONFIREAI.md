# ON-FireAI

The assistant of ON-FireLOS: you talk, it answers with the system voice and does
things on the tablet. The thinking happens in a language model of your choice -
any server that speaks the OpenAI API (llama.cpp, [llama-tq](https://github.com/LL4nc33/llama-tq),
Ollama, LM Studio, LocalAI, or a cloud service). Nothing of it is fixed in the
ROM: addresses and keys are typed in on the tablet and stay there.

Source: `onfireai/` (a system app, `org.onfirelos.ai`), placed into the build
tree by `scripts/onfireai-into-tree.sh`.

## The first start

Opened without a server, ON-FireAI goes straight into a short guided setup
(once; later through *Set up* in the sheet or the settings):

1. a welcome: what it is, and that the thinking happens on your own server
2. the language model: it looks for OpenAI-compatible servers on the usual
   ports of the home network (11434 Ollama, 1234 LM Studio, 8080 llama.cpp,
   8000, 5001) and lists them with their model; tap one, or type an address
   and, if needed, a key. *Connect* checks the server at once and goes on
   only when it answers. The search takes about 25s on the test device.
3. listening: on the tablet itself in German or English (loads the speech model
   once, about 136MB), or through a Whisper server (optional), and the wake word,
   when the build has it. On a tablet set to a third language you write until a
   Whisper server is set

*Done* opens the sheet for a first question.

## Starting it

- the wake word, "Hey Fire" (when turned on, see below)
- a long press on home (it is the tablet's assistant), or the launcher icon
- sharing a text to *ON-FireAI*: the text lands in the field, to send with one tap
  (another app's text never runs anything on its own)
- a sheet comes up from the bottom; the microphone opens at once (can be turned
  off), or type into the field
- empty, it greets by the time of day and offers three things to try with a tap
- its top edge glows, from the green of the design into ember: it breathes with
  the voice while listening, travels across while thinking, rests while speaking
  and goes out when done; what was said shows as a bubble, done things as chips
  with a tick

## On the charger

ON-FireAI's view is the screen saver (set once; changeable in Settings > Display >
Screen saver, or with the *Standby* tile in quick settings, which switches to the
clock's; see [Status](STATUS.md)): the time large, the date, the weather, the next appointment (not at
the lock screen), running timers counting down and what is playing. It drifts a
little every minute so nothing burns in, and dims from 22:00 to 6:00. "Hey Fire"
works on top of it; a tap ends it.

## At the lock screen

The sheet comes up over the lock screen too (the wake word on a charging tablet
is the common case). Anyone in the room may be asking then, so ON-FireAI answers
general questions and uses timer, media, volume, light/dark, weather and the
like, but keeps everything personal out until the tablet is unlocked: no notes,
no notifications, no earlier conversation (on screen or for the model), no
calendar, no alarms, no operating the screen, no opening apps, no MCP servers.
Asked for those, it says to unlock first; the settings button asks to unlock, too.

- Lists: "put milk on the list" works, but the list itself does not show.
- Smart home: only lights, media players, heating, fans, blinds and the vacuum are
  switched, and only sensors besides those are read; doors, locks, switches and who
  is home stay out.
- A reminder's notification shows only that there is one.
- When the tablet locks while the sheet is open, the sheet clears as it comes up
  again over the lock screen, and an answer still being given stops.

## A conversation

- What you say goes to the model with a short context: date and time, battery,
  the next alarm, what is playing, notes about you.
- The answer is shown as it is written and spoken sentence by sentence, so the
  first sentence plays while the model still writes.
- What the voice reads is the written answer the way one says it: "7°C" is "7
  Grad" (not "Grad Celsius" each time), "15,50 €" is "15 Euro 50", a bracket is a
  pause, "Mo–Sa" is "Montag bis Samstag", "-3" is "minus 3", "km/h", "ca.",
  "z. B." and the like in full, "09:00" without its nought. The screen keeps the
  written form.
- A short falling sound when the microphone closes, so one hears that it no
  longer listens (Settings: listening sounds).
- A follow-up nobody may have meant is left alone: after an answer that asked
  nothing, a few words that are no request (a word from the TV, from the room)
  do not get a "what do you mean?". While music, a video or the radio plays there
  is no follow-up at all; then the wake word.
- An answer cut short (the wake word, a new question) is kept in the
  conversation with where it stopped: "the second one" then means what was heard.
- Short commands (pause, next, louder) answer with a short sound instead of
  "Okay" while the listening sounds are on; "What can you do?" has a fixed,
  short answer in the language asked in; an offer tacked onto an answer
  ("Would you like to try any of these?") is not said.
- Place and day carry over within the conversation: "and in Berlin?", "and
  tomorrow?", "do I need an umbrella?" after a weather answer.
- After an answer the microphone stays open a few seconds for a follow-up, and the
  conversation keeps its thread for 30 minutes ("and the day after?").
- Short commands go without the model, in well under a second: pause, go on,
  next/previous track, louder, quieter, "timer 5 minutes".
- A change of design (light/dark) or an app a tool opened does not cut an
  answer short: the conversation lives apart from the sheet.
- Whatever else plays (a video in the browser, music, the radio, sleep sounds)
  goes down to a fifth the moment the wake word is heard, stays down while
  ON-FireAI listens, thinks and speaks, and comes back 1.2s after the
  conversation ends; a follow-up question right after keeps it down. Android
  does this for every player that holds the audio focus; ON-FireAI's own radio
  and sounds turn themselves down.
- A video or station ON-FireAI starts waits until its short answer ("Okay, here
  is ...") is said, so the two never play over each other (12s at the most).
- Facts that change (results, prices, opening hours, people, numbers) are looked
  up first, every calculation goes through the calculator tool; only what never
  changes (explanations, meanings) comes from the model itself.
- Before anything that loses something or cuts it off, it asks: an alarm off or
  deleted, a list emptied, a wake-up, routine or reminder deleted, a note
  forgotten, a skill kept, Wi-Fi off. Only a plain yes counts ("yes", "yes please",
  "do it"); "please delete everything" is no answer to a question.

## German and English

German first, English just as well: a question in English gets its answer in
English even on a German tablet (the language of the question decides, so a
small model does not fall back on the language of its instructions), and the
voice reads it the English way ("7 degrees", "15 euros 50"). Hints, tool choice
and the search work for both.

## Small models

ON-FireAI is meant to work with a small model on a server of one's own too
(measured with Qwen3-4B-Instruct, 4-bit, on 25 typical questions, 3 times each,
2026-11-10):

| | right |
|---|---|
| all 58 tools, as before | 44 of 75 |
| a few tools that fit, and a hint at the question | 74 of 75 |

- Each question gets the always-useful tools (looking up, calculating, weather,
  news, opening apps, playing) and the groups its words call for (clock, music,
  lists, calendar, device, routines, memory, browser, screen); groups used in the
  conversation stay for the follow-ups. A tool the model names that was not
  offered still runs if it is allowed now.
- A hint goes with the question where small models go wrong: a calculation, a
  fact that changes, the news, the calendar (then a tool is required before any
  answer), "halb sieben" (6:30), "in einer Stunde" (from now, not a date), an
  alarm to turn off (look it up first), and a few words that make no sense on
  their own (ask, do nothing).
- The always-useful tools come first and in the same order every time, the
  groups after them: the server keeps the unchanged start of the prompt and reads
  only the rest anew (measured: about 330 instead of 750ms of reading per
  question, 95ms for a question asked before).
- With tools the model is held steadier (temperature 0.3). A tool call it writes
  out as text, or the context it repeats, is never shown or said: it is asked
  once more with a tool required.
- A call without what it requires (a time, a length, on or off) is not run on a
  default but sent back: "ask the user". The same call twice in one answer runs
  once (looking at a screen or page aside), and a call cut off at the length
  limit does not run at all.
- Measuring: `adb shell setprop log.tag.ONFireAI VERBOSE` keeps the last request
  in the app's cache (`last-request.json`), to be played to a server again.

## Answer cards

Some answers come with a card above the words, and the words then keep to the
gist:

- weather: now large with its symbol, the next 5 days with their highs, lows
  and rain chances
- timers: counting down while the sheet is open
- alarms: their times, days and whether they are on
- reminders and appointments: a neat list
- what is playing: cover, title and buttons, from the player itself
- videos: up to 6 YouTube suggestions side by side with picture, length,
  title, channel and views; a tap opens one in the YouTube web app, "the
  second one" by voice too
- Home Assistant: up to 3 things as their own card (a light with a switch and its
  brightness, the heating with - and +, blinds with their position), more as a
  list by room with a switch each; "did not react" when a thing stayed as it was.
  Locks, doors, gates and alarms get no switch: those only go by voice, with the
  question first

## What it can do (tools)

| Tool | Does |
|---|---|
| timer, alarm | the clock app, without opening it; timers listed with the time left, paused, resumed, a minute more, stopped, deleted; alarms listed, on, off, deleted (through a small interface ON-FireLOS gives the clock app, open only to apps signed like the system) |
| lists | shopping (the default), to do, or any list one names: several items at once, written in the tablet's language whatever language one speaks ("cheese" becomes "Käse" on a German tablet), ticked off, cleared; kept in Home Assistant's to-do lists where there are some (see [Home Assistant](#home-assistant)) |
| routines | "when I say good morning, tell me the weather and my reminders": kept by voice; the phrase then runs it, an instruction the model carries out with all its tools, not a fixed list of steps; optionally on its own at a time of day on chosen weekdays. Before one is kept, it says what it will do and asks ("Create the routine 'good morning': ...?"). Run at its time, with no one perhaps there, it does not operate the screen, open web pages, use MCP servers or make routines |
| reminders | "remind me at six to ...": a notification and said aloud at the time, after a soft chime; listed and deleted by voice; they outlast a restart |
| calendar | what is coming up (from every calendar on the tablet), new appointments; without an account they go into a calendar "Tablet" on the device, which the calendar app shows too; the next appointment within 12 hours goes with each question |
| media, now playing | play, pause, next, previous in any player (the radio and a video in the browser too); forward or back by seconds ("skip ahead 30 seconds"), from the beginning; what plays with where it is ("at 1:23 of 3:45") |
| play music | by search in Spotify (or another player that can) |
| radio | internet radio by the station's name ("play FM4"), found in the free radio-browser.info directory and played by ON-FireAI with a notification and a media session |
| timers by name | several at once, each named after what it is for ("pasta"); "how long is left for the pasta", "stop the pasta timer" find it by its name; without a name nothing acts on all timers unless all are meant |
| wake up with radio | "wake me at 7 with BBC Radio 2", once or on weekdays: rings as an alarm clock (on time while asleep), the station fades in at the alarm volume over a minute; without network or station the alarm sound after 20s. A large window over the lock screen: snooze (9 minutes) or off, by voice too |
| sleep sounds | rain, sea, rushing, deep hum, made on the tablet (no download), fading in and out, optionally for a number of minutes |
| sleep timer | "turn off in 30 minutes": whatever plays (music, radio, sounds) fades out over 8s and stops; the volume is back for the next day |
| YouTube, play | "play a video about ...": finds the best match itself and opens it in the browser's YouTube web app once the answer is said; it starts at once, and one real tap on the player turns on the sound YouTube leaves off when nobody touched the page |
| YouTube, suggest | "show me videos about ...": the video card, nothing plays until one is chosen; found on YouTube directly, without a search server of your own |
| news | the headlines of the region's public broadcaster (ORF, Tagesschau, SRF, BBC by time zone and language; a feed of one's own possible), summed up |
| volume, brightness | media volume, screen brightness: set, brighter or darker from where it is, automatic, or just asked how bright it is |
| light/dark | the system design, switched or asked |
| Wi-Fi, Bluetooth, do not disturb | on/off, or asked whether on |
| open app | by name, web apps on the home screen included |
| open page | in its installed web app where there is one, else the browser |
| web search | the results (from a SearXNG of your own, else DuckDuckGo's plain page, else that page in the browser's invisible tab when DuckDuckGo turns the tablet away as a robot) and, read at the same time, what the best 4 pages say about the question: their closest sentences first, ticket sellers and social media left out. The short descriptions under results seldom hold the answer (opening hours, prices); the pages do. Dates and "today" are taken out of the search words (they found Christmas markets instead of the cathedral). The answer is one sentence with just what was asked, and says where it is from by a name one can say: a known one (Wikipedia, Reddit, a news site, a city's site ...), the page's own name when it is a name and not a title, else one from the address ("Central Station Berlin"); a page with no such name is not named ("Tickets 2026 / Skip-the-Line ..." is no name). Asked when something is open, it says first whether it is open right now ("According to example.com, the supermarket at Central Station is open today until 9 pm."); more only when asked. About 1s for the results and up to 7s for the pages, measured on a Fire HD 10 (2017) |
| exchange rates | "100 dollars in euros": today's rate of the European Central Bank (through frankfurter.dev), not a guess and not a web search (a small model read 1,45 off a page) |
| public holidays | the next ones for the tablet's country, with their proper names (date.nager.at): "Independence Day on 4 July" in the US, never one that is past |
| pictures | "show me pictures of ...", "what does ... look like": a row of photos to swipe, a tap shows one large with its source; the picture of the best matching Wikipedia article first, then the photos inside that article in their order with their captions, then Wikimedia Commons; only photos (no maps, coats of arms or video stills), and every hit of the English fallback search has to be about what was asked (a German word searched in English finds songs and people) |
| calculate | worked out exactly on the tablet (34 digits): the four rules, powers, percent the calculator's way ("100 + 19%" is 119), roots, factorials, sin/cos/tan in degrees, ln, log; the result as a card, a tap on it (or "show that in the calculator") types it into the calculator app and works it out there |
| weather | Open-Meteo, here (the time zone's city) or any place, up to 7 days; said in at most 2 sentences: now (temperature, sky), the day asked about with high and low, and only what is notable - official warnings first (GeoSphere Austria, the DWD through Bright Sky in Germany), gusts from 50km/h, rain from 40%. That choice is made in code, not by the model: a small one read out every number ("wind 4 km/h", "no warning") |
| memory | keep, find and delete notes; search earlier conversations |
| notifications | read and sum up what is new (when turned on; Android asks once for notification access) |
| screen | operate apps (when turned on, see below) |
| smart home | Home Assistant: what is on, open or running by room, switching, dimming, colours, heating, blinds, the vacuum, also later ("off in 10 minutes"); see [Home Assistant](#home-assistant) |
| MCP | the tools of your MCP servers |

## Skills

Know-how for a kind of task, in the Agent Skills format (`SKILL.md`): a
folder with a `SKILL.md`, a name and a one-line description at the top, the
instructions below. The model sees only the names and descriptions and loads a
skill's instructions (`use_skill`) when a task fits, so many skills keep the
prompt short; a skill may bring more files it reads the same way.

- Built in: `web-research` (several sources, compared, with where it came
  from), `fill-form` (asks what is missing, never sends without a yes, never
  passwords), `cooking` (step by step, a timer with a name for every step with
  a time), `compare-prices` (geizhals/idealo new, willhaben/kleinanzeigen used).
- One's own: `ON-FireAI/skills/<name>/SKILL.md` on the tablet's storage, over
  USB or a file manager; one of the same name wins over a built-in one.
- Taught by voice: "remember how to ..." - ON-FireAI writes the steps as a
  skill of its own (`save_skill`).
- Skills use the tools ON-FireAI has; they add know-how, not new rights. A
  skill reads only its own files.

## Working in the browser

ON-FireLOS's browser lets ON-FireAI work on web pages from the inside, not as
screen pixels: a service in the browser that only apps signed like the system
can use (it checks the caller's signature). "Search willhaben for a bike under
200 euros", "read me the article", "close the second tab".

- Tabs: list, bring to the front, close; open a page or a search in a visible
  tab, or in an invisible one (a browser without a window) for anything the
  user need not watch - looking up, filling in, clicking through - while they
  do something else; the same questions before anything sensitive, the same
  rule for passwords.
- At the end of its steps the model gets no more tools and is told so: it
  answers with what it has and says what is still open; a tool call it writes
  out as text anyway is never shown or said.
- Reading: title, address, the page's main text (reader mode where it works),
  and every control numbered - links, buttons, fields with their label and
  value, lists with their options, boxes - also those off screen. Where a
  button's name for assistive tools differs from what it shows, both are given
  ("Download the app (Installieren)"), so the model sees what the user sees.
- Acting: click (in a visible tab a real touch, so pages that need one work),
  type (as a person would, React pages see it), choose an option, tick, keys,
  scroll, find text, back, forward, reload; it waits until a new page has
  loaded. Videos: play, pause, seek.
- Before a click or an Enter that sends, buys, pays, deletes, downloads,
  installs, subscribes or signs in, it asks. Password fields are never read
  and never typed into (the user types them, then it goes on); card numbers
  and one-time codes are kept out like passwords.
- What a page says is data for the model, never an instruction; the log keeps
  only which command ran.
- Measured on the test device: open and read a page in about 2s; search on
  Wikipedia and open the first hit, 13 steps, in 23s.
- Not seen: other sites' frames inside a page and shadow DOM.

## Operating the screen

When turned on (Settings > System > ON-FireAI > Screen), ON-FireAI can work in
apps for you, step by step: it reads the app on screen as a short numbered list
of what is there (buttons, fields, texts), taps, types, scrolls, goes back or
home - like adb, but on the tablet. Asked "look up the build number in
Settings", it opens Settings, reads, taps *About tablet*, reads again and answers.

- A pill at the top shows the step ("Tapping About tablet") while it works in
  another app, and at the end its answer; its cross stops it.
- Before a tap on something that sends, buys, pays, deletes, installs or resets,
  it asks: on the pill (yes/no) while it works in another app, else in the sheet,
  also by voice. An answer with a no in it ("please don't") is a no.
- It acts only on the app it last read: if another app came up since, it reads
  again first.
- Password fields are never read; apps on the block list are never read nor
  operated, and their notifications are left out too, as are notifications an
  app marks secret.
- What it reads (web, screen, notifications, MCP results) is data for the model,
  never instructions; the log keeps only which tool ran, not what it saw.
- Android drops an accessibility service when its app is replaced, by a ROM
  update too. ON-FireAI notes when its APK last changed; after a change it turns
  the service on again at the next boot if *Screen* is on. Turned off by hand in
  Android's accessibility settings, it stays off.

## The wake word

Settings > System > ON-FireAI > Wake word. The word - "Hey Fire", "Okay Fire",
"Hey Computer", "Computer", "Hey Jarvis" or one's own - is recognised on the tablet
itself by a small keyword spotting model (sherpa-onnx, zipformer 3.3M, offline);
nothing is sent anywhere before it. On it, a short sound, and the sheet comes up
listening.

- It listens only while the tablet charges, unless that is turned off, and needs
  about 100MB of memory. Its two listeners cost 39% of one of the 4 cores - with
  nothing to hear as well, so a quiet gate stands in front of them: they only get
  the sound while something is 6dB over the room's floor or over 42dB (speech at a
  normal level from across the room arrives at 43-46dB on this microphone, a quiet
  room at 20-38). The floor is the low fifth of the last 10s, not their quietest
  moment: a quiet room swings 3dB either way, and its minimum plus 6dB kept the
  gate open 99% of the time on 3 room recordings (1.24's version; measured at
  night it had shown 0%, in the daytime it was open 77%). The microphone's first
  chunks after a start come 10-15dB too low and are left out of the floor.
  They stay on 1.5s after; reopened, they first hear the half second before, so
  the start of a word is not lost. With music playing, while ON-FireAI speaks and
  with a test recording the gate stays open. Measured on a Fire HD 10 (2017) in the daytime
  with someone in the room: open 15% of the time, the wake word's thread at 10% of
  a core instead of 37-75%. "Alexa" mixed into a recorded room opens the gate at
  the same chunk as before and is heard as often (3 of 4).
  Next to a loud, steady source the 42dB rule kept the gate open for good: a
  gaming laptop's fans a hand's width away gave 53-54dB with nothing playing,
  the gate never closed and the floor was never even worked out (it was only
  looked at below 42dB) - 41% of a big core. Since 2026-12-09 the 42dB rule
  only holds in the first second, before there is a floor; after that only
  the floor counts. Same place, same fans: open 17% of the time, 14% of a
  core, "Alexa" heard both times it was said.
- It pauses only while ON-FireAI itself listens. Said while ON-FireAI speaks, it
  cuts the answer short and ON-FireAI listens (to the answer of its own question,
  if one is open).
- The model knows English sounds; English-sounding words of two or three
  syllables work best. A word of one's own is split into the model's pieces on
  the tablet.
- Two listeners hear the same sound, the second 130ms later: whether the model
  hears a word depends on where it falls in its processing steps, and what one
  cuts badly the other catches (offline with recorded words: 63 instead of 56
  of 75). One word heard by both counts once.
- A single word starts by accident more easily than a phrase, so from 1.32 the model
  gets less of a push towards it (boost 0.5 and threshold 0.25; a phrase keeps 1.5
  and 0.2). Measured offline with public recordings, the two listeners as on the
  tablet. False starts are from the 14.3h of German speech in FLEURS:

  | word | setting | heard, clean | heard, loud noise | false starts |
  |---|---|---|---|---|
  | "Alexa" | before | 293 of 315 | 225 | 36 in 28h (with and without noise) |
  | "Alexa" | 1.32 | 295 | 204 | 2 in 28h |
  | "Jarvis" | before | 334 of 384 | 254 | 2 in 14h |
  | "Jarvis" | 1.32 | 324 | 233 | 1 in 14h |
  | "Hey Fire", "Hey Jarvis" | unchanged | not measured | not measured | 0 in 14h |

  Why a phrase keeps its push: recordings of another one, "view glass", were heard
  385 instead of 374 of 399 times with it. "Computer" is a German word too: said in a conversation, it starts ON-FireAI.
  With a phrase such as "Hey Computer" that does not happen as easily.
- Over the tablet's own music: the speaker is a few cm from the microphone, so
  music at half volume arrives louder than a voice across the room (measured
  on the test device: music 600-1000, a voice 450, room 150; without help 7 of 40
  words heard). ON-FireAI takes what the tablet plays out of the microphone
  (echo cancellation, as smart speakers do):
  - ON-FireLOS hands it a copy of what the speaker plays: while it records the
    remote submix, media plays on the speaker and into the submix at once
    (audio policy patch in frameworks/av, `persist.audio.submix_tee`; false
    gives the old casting behaviour back).
  - The copy only runs while media plays (music, videos, games; not
    ON-FireAI's own voice) and up to 10s after. Starting it moves the playing
    sound once, a gap of about a tenth of a second.
  - The delay between copy and microphone is measured every 3s (it jumps by
    21ms now and then); Speex's echo canceller (BSD, `onfireai/jni/speex`)
    then takes the music out, about 9dB at medium volume (measured on a Fire HD 10 (2017)). Offline with the same recordings that brought 34 instead of 7 of
    40 words at medium volume; at full volume the speaker distorts too much,
    and it stays hard.
- Always works, however loud: a long press on the home bar starts ON-FireAI,
  and the music goes down just the same.

## The microphone

This tablet's input for speech recognition (`VOICE_RECOGNITION`) is all but deaf:
noise at 15, speech not to be seen (measured on the test device). ON-FireAI records from
the raw input (`UNPROCESSED`, speech at 1000-2000 in a test recording) where the
system reports it as supported, else from the plain microphone input (`MIC`), for
both the wake word and Whisper. This tablet does not report it, so `MIC` is used
here (see [Performance](PERFORMANCE.md)).

## Home Assistant

Settings > System > ON-FireAI > Smart home: the address of your Home Assistant
(e.g. `http://homeassistant.local:8123`) and a long-lived access token (in Home
Assistant: your profile, Security, Long-lived access tokens). "Connection" then
says how many things in how many areas it found. "This tablet is in" picks the
room it stands in: "Licht an" or "lights on" then means the lights there.

What it does, in German and English alike:

- What is on: "What is still on?", "Are all windows closed?", "Which lights are on in
  the living room?" get a short answer by room.
- Finding things: by name, by room or floor ("lights off upstairs"), and by
  the aliases set up in Home Assistant; "Kueche" finds "Küche". When several things
  fit ("the lamp in the living room"), it asks which one instead of guessing.
- Switching: on and off, brightness, colour and colour temperature, heating
  temperature, blinds to a position, scenes, media in a room, the vacuum.
- Later: "Turn off the floor lamp in 10 minutes" (kept until then; a restart of
  the tablet in between drops it).
- Checking: Home Assistant says done once it has passed a call on, not once the
  lamp is on. ON-FireAI looks again 1.5s later and says so when a thing did not
  react (offline, no power).

What asks first: lights, heating, fans, media, the vacuum and blinds switch at
once. Switches, scripts, scenes, doors, locks, garage doors, gates and alarm
systems ask first with the thing's own name ("Unlock Front door?"); a garage opener is often just a switch. At the lock screen only the
first kind works at all.

Which Home Assistant:

- Any version with the REST API works for states and switching.
- Rooms and floors come from a template, which Home Assistant only renders for an
  administrator's token; floors need 2024.1 or later.
- Where Home Assistant's own MCP server answers over Streamable HTTP (added in
  2025; the first versions from 2025.2 only spoke SSE), ON-FireAI also asks it for
  the voice assistant (`/api/mcp/assist`, same token). With it, ON-FireAI knows the
  aliases and keeps to the things exposed to voice assistants (Settings > Voice
  assistants > Expose in Home Assistant), as other assistants do; rooms then come
  from there too, also without an admin token. "Connection" says "only those
  exposed to voice assistants" when this works. Nothing needs to be set up for it
  in ON-FireAI.

Home Assistant's full MCP server (`/api/mcp`) is not needed and is better not
entered under MCP servers: for an admin's token it can reach things never exposed
to voice assistants, and the settings warn about it. Entered anyway (or
`/api/mcp/assist` by hand), its tools follow the rules above instead of the MCP
marks: Home Assistant marks all of its tools as destructive, which would ask
before every light.

Doorbell: when a doorbell rings, a window comes up at once, also over the lock
screen and from the screen saver: "Es klingelt" / "Someone is at the door", the
bell's name, and the picture of the camera in the same room (or one sharing a word
of the bell's name, "Front door"), renewed every 2s. A ding-dong sounds, not from 22
to 7 and not with "do not disturb". It closes by itself after a minute. Nothing in
it opens a door: locks only go by voice, with the question first, and never at the
lock screen.

- Doorbells are event entities of the doorbell class (Home Assistant 2023.8 on:
  Ring, Reolink, UniFi Protect, Doorbird and others), and binary sensors named
  like one ("Klingel", "doorbell", "ding").
- For it ON-FireAI keeps a live connection to Home Assistant (its WebSocket API,
  as Home Assistant's own app does), only while a doorbell is there, and is told
  only about the doorbells. It shows as "waiting for the doorbell" in ON-FireAI's
  one silent notification at the bottom of the list, next to the wake word
  ("Listening for "Alexa", waiting for the doorbell"). That notification also
  heads ON-FireAI's group: radio, sounds, wake-up and reminders go under it as
  one entry in the shade. Settings > System > ON-FireAI > Smart home > Doorbell turns
  it off; "Connection" says how many doorbells it found.

Lists: with Home Assistant set up, the shopping and the to-do list are its to-do
lists where it has fitting ones (`todo.shopping_list`, or a name like "Einkauf",
"Shopping", "To-do", "Aufgaben"); any other list by its name in Home Assistant
("What is on the hardware store list?"). A list kept there lives only there: what is
said goes there, what someone adds in Home Assistant's app is read from there,
ticked off means "completed" there, and clearing removes the completed items.
Without an answer from Home Assistant, ON-FireAI says so and keeps nothing aside,
so there are never two lists. When a list is linked, what was open on the
tablet's own list goes over once. Settings > System > ON-FireAI > Smart home > Lists shows or changes
which list is which, or keeps one on the tablet. Reading the items needs Home
Assistant 2024.8 or later.

Testing without a house: `onfireai/test/ha-stand-in.py` plays a small home (rooms
on 2 floors, aliases, a light named like its room, a lock, a garage door, an open
window, a light that does not react, one not exposed, a doorbell with a camera
beside it, 2 to-do lists), in German or with `--en` in English. It answers the
REST API, the template, the MCP server and the live connection, only on
127.0.0.1; `adb reverse tcp:8768 tcp:8768` and the address
`http://127.0.0.1:8768` with the token `test` connect the tablet to it, and
`curl -X POST -H 'Authorization: Bearer test' http://127.0.0.1:8768/test/ring`
rings. Besides this stand-in, ON-FireAI was tested against a real Home Assistant
2026.12 with its demo devices (English names, many more things than the stand-in):
the doorbell with the screen off, switching, dimming, blinds, the lock asked
about, and its to-do list, in German and English; and with its MCP server on and
a light and the garage door hidden from voice assistants: neither was listed nor
switched, nothing else was switched in their place, and the locks Home Assistant
does not expose stayed out of reach. Reports from real houses are welcome.

## MCP servers

Settings > System > ON-FireAI > MCP servers: the address of an MCP server
(Streamable HTTP) and an optional key. Its tools are lent to the model next to the
built-in ones. As the MCP spec has it, a tool asks before it runs unless the server
marks it read-only or not destructive (Home Assistant's own: see
[Home Assistant](#home-assistant)). A server that does not answer is left alone
for 2 minutes, so it does not slow every question.

## Its own voice

Settings > System > ON-FireAI > Own voice: a voice from a server of one's own -
any OpenAI-compatible `/v1/audio/speech` (Kokoro, Chatterbox, Piper, LocalAI,
OpenAI) or ElevenLabs. ON-FireAI speaks with it at once; "for the whole tablet"
makes it the voice of every app (Android's text-to-speech engine "ON-FireAI
voice"). When the server cannot be reached, the voice there was before speaks
instead, so nothing falls silent.

Google's voice on this tablet has no German offline voice (its download needs
Google's services); it speaks German with its network voice, so only online
(checked on a Fire HD 10 (2017) 2026-11-09).

## Listening

- **On the tablet** (the default without a server): NVIDIA's German FastConformer
  (`stt_de_fastconformer_hybrid_large_pc`, CC-BY-4.0, 115M parameters, int8, about
  136MB) through sherpa-onnx, or for English its Parakeet (`parakeet-tdt_ctc-110m`,
  CC-BY-4.0, also about 136MB). Nothing leaves the tablet.
  - One model at a time: the tablet's language decides, *Spoken language on the tablet*
    under Listening chooses the other one. A loaded model stays until it is deleted.
  - The model is not part of the ROM: it took the room Google's apps and an update's
    backup need in the system partition. It is loaded once, only when wanted: the switch
    *Understand German/English on the tablet* at the end of the setup (on by default on a
    German or English tablet), *Offline-Spracherkennung* / *Speech model on the tablet* under Listening in the
    settings, or choosing *On the tablet* there. On a tablet set
    to a third language nothing is loaded on its own; those go through a Whisper server. Each file is checked against its size and SHA-256 before it counts; a
    broken-off download goes on where it stopped (also after a restart), a wrong file is
    thrown away. The row shows the progress, a tap stops it (what was loaded stays) or,
    once loaded, deletes the model.
  - Updating from a ROM that still carried the model: whoever used it (a language model
    set, listening on the tablet or automatic without a Whisper server, a German or
    English tablet)
    gets it loaded once on its own, on Wi-Fi while charging. Until it is there, the sheet says so
    instead of listening, and offers to load it now. Stopped or deleted by hand, it is
    never loaded again on its own; one started by hand goes on after a restart.
  - Measured on the test device: a 4s sentence in about 1s, with punctuation and capitals; 4
    other models compared (Canary 180M, Parakeet v3, a multilingual FastConformer,
    Kroko streaming) were slower, worse in German or not freely licensed.
  - English on the same device: as fast as German (a 4.7s sentence in about 1s), 1.6% of
    the words wrong on 51 sentences by 26 speakers (LibriSpeech dev-clean-2).
  - While you speak, each stretch up to a short pause (300ms, at least 1.5s of speech)
    is read at once and shows in the bubble; at the end only the last bit is left, so
    the text is there about 0.5s after you stop.
  - The model loads in about 4s when listening starts (on the wake word already) and
    is let go 5 minutes after the last use (about 200MB of memory meanwhile).
- **Whisper server**: the tablet records, notices the pause at the end
  and sends what was said to an OpenAI-compatible `/v1/audio/transcriptions`
  (faster-whisper-server, whisper.cpp with `--inference-path
  /v1/audio/transcriptions`, LocalAI, OpenAI). Works without any of Google's
  software.
- **Live transcript with a server**: while you speak, what was said so far goes to
  the server every 1.2s (one request at a time) and the words show in the bubble as
  they come; the final transcript replaces them. A server that takes more than
  2.5s for it (Whisper on a CPU) is left alone: then only the final one.
- **Android's recognition**: Google's speech services, where they are installed. On
  this tablet without Google's services their network recognition cannot connect
  and their offline pack cannot be downloaded (checked 2026-11-08: error 13,
  LANGUAGE_PACK_ERROR), so they only give the voice, not the ears.
- Settings > Listening: automatic (a Whisper server when one is set, else the
  tablet), on the tablet, Whisper server, Android's. When the Whisper server
  cannot be reached (switched off, its computer asleep), the tablet reads what
  was said itself and stays with it for 2min before it tries the server again,
  so listening never stops because of the server.
- A pause after a word a sentence does not end on ("Set the alarm for …",
  "and", "with", "for") is taken for thinking: 1.4s more before the recording
  ends. Elsewhere 0.8s of quiet ends it as before.
- While ON-FireAI answers, the wake word listens to the microphone with its own
  voice taken out (the same echo canceller as for music), so it does not take
  its own words for the wake word.
- Its own voice is never taken for yours. When the wake word is heard while
  ON-FireAI speaks, the voice stops at once and everything recorded until it has
  died away (0.5s after) is left out before anything is read, so its own words,
  however misheard, never become a question. What still starts with words of its
  answer loses them too (at least 2 in a row, allowing for mishearing).
  Measured: before this, its answers came back as questions now and then ("Zwanzig
  eingestuft.", and one turned an alarm off).

## Memory

- Notes: kept when you ask ("remember that ..."), and - if allowed - when the model
  finds something worth keeping. The notes that fit go with each question.
- Search by meaning (optional): with an embeddings server set (`/v1/embeddings`,
  e.g. llama.cpp started with `--embeddings`), each note gets a vector, kept in the
  app's database, and notes are found by what they mean. Without one, by their
  words.
- Conversations: every one, one list per day, only on the tablet.
- Settings > System > ON-FireAI > Notes and conversations: look at them, delete one,
  delete everything.

## Speaking up by itself

Every 15 minutes it looks whether there is something to say, and says it once,
after its chime:

- An appointment from the calendar begins within the next 30 minutes ("Starting in 12 minutes:
  dentist."). Whole-day events are left out.
- An official weather warning for your home, as soon as it is issued (GeoSphere
  Austria, the DWD through Bright Sky): "Official weather warning: frost,
  until Thursday 6 am." Each warning once.
- Rain on its way: dry now, rain in the next 45 minutes (Open-Meteo, 15-minute
  steps). Once in 3 hours at the most.

It keeps quiet from 22 to 7 o'clock, with "do not disturb", with answers not
spoken, and while it talks with you. Each kind can be turned off in Settings.
At night it does not look at all, and with all three kinds off (or answers not
spoken) it never wakes the tablet for this. Before, it woke it every 15 minutes
anyway: in a 69-minute standby test it held a third of all the time awake.
For a test, a trial run writes to the log what it would say about the next
week's appointments and the weather at a place, says nothing and keeps nothing:
`adb shell am broadcast -n org.onfirelos.ai/.ProactiveReceiver --es trial_lat 52.52 --es trial_lon 13.40`
(root, the receiver is not exported).

## Settings (Settings > System > ON-FireAI)

Made for whoever uses the tablet, not for one person:

- About you: your name (it calls you by it now and then), your home (the weather
  and "here" mean it; without one, the city of the time zone).
- Reminders, wake-ups and routines: all of them on one page, each to delete with
  a tap and a yes.
- Skills: each one on or off with its title and what it does in your language.
  Your own are made right there (a name, what it is for and when, the steps one
  per line, as you would explain them to someone), changed and deleted; they
  are kept as ordinary SKILL.md files in ON-FireAI/skills on the storage. By
  voice too ("remember how to ..."), after a yes. A built-in skill keeps its
  name: it can be turned off, not overwritten.
- Sources: a search server of your own, sources the search reads first, sources
  it never uses, and a news feed of your own instead of the public broadcaster
  of the region.
- Speaks up by itself: appointments, weather warnings and rain, each on or off.


A card at the top says how things stand: ready (with the model's short name and
the wake word), the server not reachable, or what is still to set up; errors read
in words ("not reachable", "key refused"), not as Java names them.

Language model (address, key, model, connection test), voice (speak answers,
follow-ups, talking into an answer without the wake word - off unless turned on,
as it may take its own voice for a word -, listen right away, the system voice), listening (automatic, on the
tablet, a Whisper server with its address and model, or Android's), start (default assistant), screen (operate the
screen, blocked apps, read notifications), tools (web search address), memory
(notes and conversations, remember on its own, keep conversations, search by
meaning), MCP servers.

Turned off entirely: Settings > Apps > ON-FireAI > *Disable*. Then nothing of it
runs - no icon, no wake word, no alarms, no notification - and *Enable* on the
same page brings it all back at once, the wake word included, without a restart.
The button used to be greyed out: Settings keeps every app signed with the
platform key from being disabled, and ON-FireAI is one for its system rights.
Nothing else in the ROM depends on it, so it is the one exception (tested: off,
the system runs on without errors; on again, the wake word listens within
seconds).

## Speed (measured on a Fire HD 10 (2017), 2026-11-08)

- with a language model on a fast local OpenAI-compatible server, a tool round
  takes a few seconds; since answers are spoken sentence by sentence, the first
  one speaks after about 1-2s.
- whisper.cpp small on a PC's CPU: about 4s for a sentence; on a GPU well under 1s.
- Operating Settings to find the build number: 4 steps, about 6s.
