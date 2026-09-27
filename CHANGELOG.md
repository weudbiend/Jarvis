# Changelog

Semantic versioning, as required by README §41. Each entry records what changed,
why, which modules it touched, what it does not do, and what was actually tested
(master instruction §51).

## Unreleased — record it instead of guessing it

**Why:** a command built by hand, carefully, by somebody who writes software —
and it stopped at step 3. The step said "type into the field called Search",
and Telegram has no field called Search until the magnifier is tapped. There
was no way to know that from a form, and no prettier form would have helped.
The answer is to stop asking people to predict screens they cannot see.

### Added

- **Record a command.** Press Записать, JARVIS gets out of the way, you do the
  thing yourself — open the app, tap the magnifier, type the name, open the
  chat, write the message — and when you come back to JARVIS the steps are
  already there, in the order they happened, aimed at what was actually on the
  screen. The magnifier records itself. Then name it and save.
  Taps are recorded by what is written on them, or by what they are described
  as for a screen reader, which is how an icon with no text still becomes a
  step anybody can read and edit. Typing is one step per field, not per letter.
  A tap with nothing to identify it by is left out rather than guessed at.

### Changed

- **A failing step says why.** "Остановился на шаге 3" is a number; "шаг 3: на
  экране не было того, что нужно этому шагу" is something its author can act
  on. Every tool error now has a sentence in the user's language.
- **The steps read as a chain.** Each one is numbered, with an arrow to the
  next, and shut by default: one line saying what it does — "Напечатать «Доброе
  утро» в поле «Сообщение»" — and the fields only open for the step being
  changed. Four identical cards of open text boxes made the order impossible to
  see, which was the fair complaint about the first version.

### Still not a canvas

A block-and-arrow editor, or a website version of one, would have drawn that
same wrong third step more beautifully. What was missing was not the shape of
the editor but the knowledge of what is on the screen, and recording is where
that comes from. The chain view is the honest amount of drawing this needs.

## Unreleased — the editor in the user's own language, with answers instead of blanks

**Why:** a screenshot of the action list, all of it in English, and the plain
verdict: how is anybody supposed to know what to type? "Tap an element on
screen" is written for a model. A person building a command needs "Нажать" and
an example.

### Changed

- **Every action is named in the user's language** — Нажать, Напечатать текст,
  Прокрутить до, Открыть приложение — with a sentence saying what it does. The
  model keeps its own English contract, which is what it is good at reading;
  the editor keeps its own words. An action with no translation still appears,
  under its own name, so a new capability is usable before it is worded.
- **A field that means "an app" is the list of apps on this phone**, searchable,
  instead of a box to spell Telegram into.
- **A field with a fixed set of answers is a row of buttons** — up, down, left,
  right — taken from what the action itself declares, not from a table here.
- **A free-text field comes with examples you can tap**: Поиск, Отправить,
  Сохранить for a tap; {текст} for typing. Tapping one fills the field.
- **Conditions are behind "Добавить условие"** instead of two empty boxes under
  every step. Most steps do not need one, and the ones that do are still one tap
  away.
- **Actions that make no sense inside a command are gone from the list** —
  saving a protocol, listing protocols, taking a screenshot. Those are things to
  say to JARVIS, not steps in a sequence.

## Unreleased — build a command by tapping, not by typing code

**Why:** a command you can only make by saying "remember that" can only be made
out of something JARVIS already did. People want to build one from nothing —
open this, turn that on, play something, stop it — and they should not have to
write a line of anything to do it.

### Added

- **A step editor.** Name it, add steps, fill in the fields, save. Each step is
  picked from a list of everything this phone can do, with a sentence saying
  what it is, and anything that sends or spends is coloured so it is seen before
  it is added rather than after. Steps move up and down and delete.
  The fields are not hand-written forms: every action already declares its own
  arguments and what each one is for — the same contract the model is given — so
  the editor draws them, and a capability added tomorrow is editable the same
  day for free.
- **Conditions in the editor.** Every step carries the same "skip this unless
  the screen says…" the model can write, in two plain fields. That is what makes
  a command survive an app that opens where it likes.
- **The author travels with a shared command.** A name, when the person chooses
  to give one, shown on the card of anybody who receives it.
- **Tapping a command opens it**, rather than running it. Running stays an
  explicit button, because some of these send things.

### Sharing has always been a copy

Worth saying plainly, since it was asked: sending a protocol copies it. The
author keeps theirs, unchanged, and can send it again to anybody else.

### Not done: selling

A marketplace is a different system — a catalogue on the server, a payment rail,
author identity, moderation, and the operator's own account paying nothing. It
is written up in `docs/ARCHITECTURE.md` under "Protocols, and what selling them
would take". The parts that would otherwise need redoing later are in place: the
author travels with the document, ids are minted on receipt, and every imported
step is reviewed before it can run.

## Unreleased — commands of your own, and the right to give them away

**Why:** the cheapest request is the one nobody has to think about. Working out
what "открой телеграм и напиши маме привет" means is worth paying for once; the
tenth time it is the same seven taps in the same order, and paying to have them
thought out again is paying for nothing.

### Added

- **Protocols: the user's own commands.** A name and the steps behind it. Saying
  the name runs the steps — no model, no network, no tokens, and it works with
  no signal. They are made by saying "запомни это как «утро маме»" after
  something worked, and the model saves what the turn actually did.
  `{текст}` in any step takes whatever the user says after the name, so "напиши
  маме что опаздываю" types "что опаздываю".
- **Sharing.** A protocol, or all of them at once, goes out as a short document
  through whatever the phone already shares text with — a chat, an email, a
  note. No account, no server, nobody's permission. What arrives is read,
  written out step by step, and kept only when the person says so: ids are
  minted here rather than taken from the document, anything irreversible is
  called out above the steps, and a protocol naming a tool this phone does not
  have is refused whole rather than imported half-working.
- **One button for several.** Tick any number of commands and run them in order,
  or send them all in one go. A morning that opens three apps is three protocols
  and one tap.
- **A screen for them**, under "Мои команды": what each one does, what it is
  made of, where it came from.

### Not a return to scripts

A protocol is written for one phone, by its owner or by the model on their
behalf — never by us, in advance, for every app. Running one goes through the
same executor, the same confirmation for anything irreversible, the same
verification and the same conditions as a step the model asked for: a shortcut
past the thinking, not past the safety. When one breaks it says which step
stopped it and stops, rather than quietly doing something else; asking JARVIS to
do the job properly is one sentence away, and the model is still the thing that
knows how.

### Tested

New tests: a saved command runs with the gateway untouched and the spoken
remainder typed into its slot; a broken protocol names its failing step instead
of falling through; a request that is not a saved command still reaches the
model; the matcher takes the longest matching name, forgives a misheard ending
and refuses a sentence that merely mentions a name; a shared document survives
the round trip, arrives marked as somebody else's with an id of our own, and is
refused when it names unknown steps.

## Unreleased — the plan includes the surprises

**Why:** "он открыл Telegram, там был другой чат, и он не догадался нажать
Назад". Deciding that needed a whole extra call to the provider — act, look,
decide — and the model is perfectly capable of deciding it in advance.

### Added

- **Conditional steps.** Any step of a plan may carry `when_screen_has` or
  `unless_screen_has`. The device checks it against the screen in front of it at
  the moment that step comes round, and skips the step when it does not hold —
  no model call, no round trip. `press_back {"unless_screen_has": "Чаты"}`
  followed by the search and the name is one answer that copes with an app
  opening wherever it likes. The conditions are written by the model for this
  request, not by us for every request, which is the difference between a plan
  and a macro. A skipped step is the plan working: the steps after it still run.
- **A dropped recognition session is rescued.** The recogniser can report good
  words along the way and then end with "no match" — it heard the sentence,
  watched the silence after it, and decided it never had one. The user watches
  their own command appear in the panel and be answered with "I didn't catch
  that". What was heard is now submitted instead, when it is long enough to be a
  request.

### Changed

- **The strongest model does the thinking.** Opus 5 replaces Sonnet 5 on the
  reasoning and vision tiers. The arithmetic changed with the call count: when a
  request was fifteen calls the model had to be cheap, and at two or three the
  question is which model gets it right the first time. It is one environment
  variable — `JARVIS_MODEL_REASONING` — in either direction, and the deployment
  guide carries the honest cost of both.
- **Effort is set to medium on the models that take one**, so that thinking —
  which is billed as output, and on Opus is the most expensive thing in the
  request — stays proportionate to a step that says "read this screen, write the
  next few taps". Never sent to Haiku 4.5, which returns a 400 for it.
- **8000 output tokens instead of 1200.** Reasoning tokens count against that
  ceiling, so a model that thinks before it answers would have hit it in the
  middle of planning the first step. Nobody is billed for room, only for what is
  written.

### Tested

`go test ./...` in `backend`, including the new guard on which models may be
sent an effort level. New device-side tests: a conditional step is skipped
without a model call and the steps after it still run; a condition that holds
runs the step and never reaches the tool; conditions match loosely, and an
unreadable screen lets the step run rather than stalling the request.

## Unreleased — eyes first, then one call per command

**Why:** a diagnostics report where every single `read_screen` came back "No
window is currently readable". The agent opened Telegram, could not see it,
opened it again, and spent the whole request that way — which from the outside
is an assistant with no judgement, and was reported as exactly that. It was
blind, and nothing anywhere said so.

### Added

- **Blindness has a name now.** When the service is bound and hands over nothing
  twice in a row, the phone says so: a red banner on the main screen, a distinct
  spoken answer, and a log line naming every window the service returned with
  its type, its package and whether its root opened. "Grant this permission" was
  the wrong sentence for a switch that is already on; the remedy is off and on
  again, and that is what it now says.
- **One call, one command.** The model may write the answer in the same reply as
  the steps — "Готово, отправил маме" alongside the taps that send it. When every
  step runs and the screen confirms the last one, that sentence ends the turn.
  A plain request is now a single exchange with the provider. The guard is
  absolute: one failure, one step that never ran, one unverified effect, and the
  sentence is discarded and the model gets the screen.

### Changed

- **The wake word opens the microphone straight away.** Six seconds passed
  between hearing the name and the recogniser starting, because the greeting had
  to be spoken to the end first — and the user, reasonably, spoke their command
  into those six seconds. With the panel granted it appears instantly and says
  "Слушаю", which answers "was I heard?" faster than any sentence. Without the
  panel, the greeting still happens.
- **Every step reasons.** The cheap model no longer carries out the plan. "The
  app opened on somebody else's chat, so go back first" is a step, not a plan,
  and the model that does what it is told does not think of it. Affordable
  because a request is two or three calls now instead of twelve — the difference
  across them is about a cent.
- **Nothing is spoken before it is decided.** Replies used to be read aloud a
  sentence at a time as they arrived. With prose and steps in the same answer
  that would mean announcing "отправил" while the taps are still running, so the
  answer is now collected before any of it is said.
- **A screen that is no longer in front is quoted without element ids.** The ids
  are handles into the current reading; quoting them from the screen the user
  called from would tap whatever now holds that number.

### Tested

`go test ./...` in `backend`. New device-side tests: a closing line finishes the
command in one provider call; the same line is discarded when a step fails and
when the screen will not confirm the last step; carrying out a plan routes to the
reasoning model.

## Unreleased — the request that never left the phone

**Why:** "the voice input does not work" turned out to be one line in a trace —
`gateway: NotSignedIn`. The wake word heard the name, the recogniser wrote the
sentence down, and then the request stopped on the phone because there was no
session. Nothing about that was visible: not on the main screen, not in the
diagnostics, not in the answer. The same blindness applies to the server — a
change that was never deployed and a change that did not work look identical
from here.

### Added

- **Session and server on the diagnostics screen**, above the traces: whether
  there is a session and for how long, how the token is being stored, which
  server this build talks to, and which prompt that server is running. The
  prompt is reported by the backend as an eight-character fingerprint of its own
  system prompt, so "did the server get updated?" is now answered by looking.
  The exported report carries the same lines under `[session]`.
- **A banner on the main screen when there is no session**, before the
  permission warnings, with a button that opens the account screen. Every
  request fails without it, and failing silently is what made this look like a
  broken microphone.
- **The screen JARVIS was called from.** A snapshot is taken the moment a turn
  begins — before the panel is up, before the microphone opens — and is used
  when the live read has nothing to offer: our own window in front, or nothing
  readable at all. It is labelled as a moment ago rather than as now, and it
  expires after two minutes, because a stale screen is a confident wrong answer.

### Changed

- **A name inside a label is the name.** Accessibility labels are written to be
  read aloud, so one row of a chat list arrives as "Группа. Pablo. Без
  уведомлений. Получено в 15:49. Искать" — seventy characters of which the name
  is six. Edit distance scored that pair at about 0.2, so tapping the chat by
  name came back "nothing on screen clearly matches" while the row sat there
  saying it. Containment now wins outright, with a floor of three characters so
  a two-letter query cannot match everything on the screen.
- **The token store repairs itself.** A keystore entry and the file it encrypted
  can come apart — a restore, an update, a vendor keystore that lost the alias —
  and from then on every read threw and the session lived in memory, which on
  this hardware means signed out again within minutes. It now discards both and
  rebuilds once before falling back, and says which of the three happened.
- **read_screen is no longer offered while the screen is attached**, and
  take_screenshot is no longer offered in the middle of a task. One trace of a
  single command had six read_screen calls against a screen sent with every one
  of those same requests, and a six-second vision call asking which app was in
  front of a screen listed underneath the question in words. The prompt has said
  not to since build 99; a tool that is offered gets called, so these two stop
  being offered when they cannot add anything.
- **Twelve steps per request, not twenty.** With six actions allowed per step
  that is seventy-two actions — further than any real request goes — and it caps
  what one command can cost.

### Tested

`go test ./...` in `backend`. New device-side tests: the tool list drops
read_screen while a screen is attached and keeps it when nothing can be read; the
screen at invocation is remembered, ignored when it is our own window, and
forgotten when it is stale; our panel being in front no longer hides the screen
behind it from the model.

## Unreleased — one answer, several steps

**Why:** a command cost ten to fifteen cents and took half a minute, and the
reason for both was the same: the loop asked the model for one step at a time and
paid for the entire prompt again on each. Tapping a search field and typing a
name are not decisions — they are the plan the model already had — so they are
now sent together, and the calls to the provider are spent on the steps that
really are decisions.

### Changed

- **A batch of steps per answer.** `AgentLoop` runs every call of one decision in
  order and stops at the first that fails, reporting the rest to the model as
  "not attempted" along with the screen it actually ended on. "Open Telegram, tap
  search, type мама, submit" is one call to the provider instead of four. Bounded
  by `AgentLoop.MAX_BATCH` (six), because past that the model is guessing at
  screens nobody has looked at.
- **The prompt says when not to batch.** Which row of the results is the user's
  own chat, whether an album is the soundtrack or a review, what to do about a
  screen that is not what was expected: those end the batch. Fewer calls must not
  mean less judgement, and the prompt is explicit that batching is not an excuse
  to skip a choice.
- **Half the waiting is gone.** Inside a batch only a launch and the last step
  wait for the screen to settle — a second and a full view-tree walk each. The
  step that follows is better evidence than a second look: typing into a search
  field only succeeds if the tap opened it, and if it did not, that step fails and
  the real screen comes back.
- **A cache prefix that matches.** The current screen used to travel as a second
  system block, which put it inside the cached prefix and broke the match on every
  step; it is now a user turn after the prompt. The tool definitions and the system
  prompt — six thousand tokens, identical on every step of every request — are read
  back at a tenth of the input price instead of paid for in full each time.
- **The prefix is kept for an hour.** Five minutes covers the steps of one command
  and nothing else, so somebody who comes back ten minutes later paid to write the
  whole prompt again. An hour costs twice the input rate to write rather than a
  quarter more, and every read pushes the expiry back for nothing — so a day of use
  writes it once.
- **No breakpoint on the conversation.** The server keeps no conversation between
  steps, so the end of the message list is new every time. Marking it wrote a cache
  entry nothing would ever read, at a quarter more than sending it plainly.

### Not done here

Photos, videos and files still cannot be shared: that needs a media permission the
app has never declared. The UI has had its layout fixed but not a design pass.

### Tested

`go test ./...` in `backend` (the new tests pin the message layout, the single
cache breakpoint and the batching rules in the prompt). On the device side, new
`AgentLoopTest` cases cover: four steps on one answer with two calls to the
provider, a failure abandoning the rest of the plan, an over-long answer being cut
off rather than run blind, one settle wait for a three-step batch, and a batch that
stopped early sending the screen it ended on rather than the one it launched into.

## Unreleased — an answer where you already are

**Why:** being called by name while Telegram is open and then dragged into a
full-screen assistant is not an assistant, it is an app — and it takes away the
thing the request was usually about.

### Added

- **A panel over other apps.** While a turn is running JARVIS shows a small
  window at the bottom of the screen: what it is doing, what it heard or said, a
  field to type in, a microphone button and a close button. It appears when a
  turn starts, stays six seconds after the answer so it can be read, and takes
  itself away. A new turn cancels a pending dismissal.
- **`OVERLAY` capability**, with its row in the Permission Center and copy in
  three languages. Granted by hand in Settings, never at runtime, and JARVIS
  works without it — it just has to open its own screen to say anything.

### Deliberately not Compose

The panel is built from plain views. A `ComposeView` outside an activity needs
lifecycle, saved-state and view-model owners attached by hand, and getting any
of them wrong is a crash at the exact moment the user is being answered. There
is nothing in a status line, a label and a text field that needs Compose.

### Tested

- 78 Kotlin tests across the pure-JVM modules. The panel is Android UI and is
  not covered by them: CI compiles it, and only a phone can say whether it looks
  right.

## Unreleased — silence when nobody is talking

**Why:** "I hear it every second, and it infuriates me." Waiting for the wake
word meant restarting the platform recogniser every couple of seconds, and on
Android 12 every start plays the system tone.

### Added

- **`SpeechGate`** — the microphone is read directly, which makes no sound, and
  the recogniser is started only once the level rises above the room. A quiet
  room now costs nothing and makes no noise. The threshold is measured rather
  than fixed, because a bedroom and a car have nothing in common, and it drifts
  upwards slowly so a room that gets noisier does not hold the gate open.
  This is the shape Google's assistant uses — a cheap always-on listener in
  front of the expensive one — in the small.
- **`scroll_to_text`** — scrolls a list until an item is visible and says which
  element it is. Finding a chat in a list that does not fit on screen used to be
  a scroll and a re-read per screenful, several round trips to the model for one
  intention, and the step budget ran out before the list did.

### Not done

- A real keyword model, which would also catch the start of the word, needs a
  trained model shipped in the APK — tens of megabytes. `WakeWordDetector` stays
  an interface for it.
- The Gemini-style panel is not built.

### Known trade-off

- The gate opens on any sound above the room, not on the wake word, so a
  conversation nearby still starts one session — the recogniser decides whether
  the name was in it. And because the session starts after speech has begun, the
  first fraction of the word can be clipped; the fuzzy matching in
  `WakeWordMatch` exists to absorb exactly that.

### Tested

- `go test ./...` green; 78 Kotlin tests across the pure-JVM modules. `SpeechGate`
  is Android audio and is not covered by them — CI compiles it, and only a phone
  can say whether the threshold is right.

## Unreleased — a text field that keeps up with the keyboard

**Why:** deleting one character from the wake-word field took four or five
presses of backspace.

### Fixed

- **The wake-word field was round-tripping every keystroke through storage.**
  Its value came from the saved settings and every change was written back
  through `onUpdate`, which goes to disk and returns asynchronously. Between the
  keystroke and storage answering, the field still held the previous text, and
  the next recomposition put it back — so most backspaces were undone before
  they landed. The field keeps its own state now; the saved value follows behind
  and never argues with the keyboard.

### Tested

- 78 Kotlin tests across the pure-JVM modules, unchanged. The field itself is
  Compose UI and is not covered by them; CI compiles it.

## Unreleased — the agent could not see the screen it had just opened

**Why:** a diagnostics export said it outright.

    open_app    args={app_name=Telegram}  result=Success  data={package=org.telegram.messenger}
    read_screen args={}                   result=Failure  TARGET_NOT_FOUND
                                                          "No window is currently readable"

Telegram opened. Twelve seconds later the agent asked what was on the screen and
was told nothing was. Stage two — find the chat — never had anything to work
with, which is why three-stage requests never got past stage one.

### Fixed

- **`rootInActiveWindow` returns null, routinely.** It is null during window
  transitions and for a while after a large app launches, and the controller
  treated that as "no window is readable" and gave up. It now asks several times
  over a second, and falls back to the service's window list — preferring the
  focused application window, then the frontmost one — which answers when
  `rootInActiveWindow` will not. The same fallback covers element lookup and
  scrolling, which had the identical bare null check.
- **`flagRetrieveInteractiveWindows` is back.** Removing it last release, on the
  grounds that nothing enumerated windows, was wrong on both counts: the window
  list is now the fallback that makes reading reliable, and it is empty without
  the flag.
- **The wake word's notification could never be silenced.** A notification
  channel is owned by the system once created; lowering its importance or
  muting it does nothing to a channel that already exists. The first version was
  audible, so the change that was supposed to silence it changed nothing on any
  phone that had run the earlier build. The channel has a new id and the old one
  is deleted.

### Changed

- **The wake word is off until the user turns it on.** Listening for it means
  restarting the platform recogniser every few seconds, and on Android 12 every
  start plays the system's own tone. There is no flag to suppress it — the
  on-device recogniser that stays quiet needs API 33 — so on the phones this
  ships to the choice is an assistant that answers its name or a phone that
  beeps all day. That is a choice to offer, not one to make for someone.

### Tested

- `go test ./...` green; 78 Kotlin tests across the pure-JVM modules.
- The Android modules are not compiled here (this environment's network policy
  blocks `dl.google.com`); CI builds them.

## Unreleased — speech that is not JARVIS, and a launch it waits for

**Why:** two reports after the server finally caught up. Selecting JARVIS as the
phone's speech recognition service made it completely deaf. And "open Telegram
and send a message to the group pablo" opened Telegram and then stopped, saying
the app had closed again.

### Fixed

- **JARVIS could be made to listen to itself.** It declares a `RecognitionService`,
  because a `VoiceInteractionService` must name one — and declaring it also puts
  JARVIS in the system list a user picks their recogniser from. Both the app and
  that service resolved a recogniser with `createSpeechRecognizer(context)`,
  which binds to whatever the system has selected. With JARVIS selected, the app
  bound to JARVIS's own service, which delegated by asking for the default
  again, straight back to itself. A delegation loop does not fail — it simply
  never answers, so speech stopped working completely with nothing in the logs.
  Both sides now resolve a service by name, from services belonging to other
  apps, and report honestly when the phone has none.
- **An app that was still starting was called a failure.** `ScreenVerifier`
  looked once, 1.2 seconds after the launch. A cold start of a large app on a
  loaded phone takes several seconds, so the check found JARVIS still in front
  and reported that the app had not opened — and the model, with nothing else to
  go on, abandoned requests it was one step into. It now watches until the app
  arrives or eight seconds pass, returning the moment the foreground changes, so
  a fast launch is still confirmed fast.

### Added

- **`share_to_app`**, for sending text or a link through a messenger. Driving an
  app's own interface is nine steps that depend on one app's layout and cannot
  carry a link as a link; the share intent is the one thing every messenger
  implements identically. The app opens with the content attached and asks which
  chat, which is also the safest confirmation available for something leaving
  the device — nothing reaches anyone until the user taps a chat. The prompt
  explains when to prefer each route.

### Not done

- Photos, videos and files are not shareable yet. That needs a media permission
  this app has never declared, a capability in the permission centre and its
  copy in three languages — worth doing properly rather than half-blind, and
  next after these land.

### Tested

- `go test ./...` green; 78 Kotlin tests across the pure-JVM modules, one new:
  an app that only reaches the foreground on the third look is waited for rather
  than declared missing.
- The Android modules are not compiled here (this environment's network policy
  blocks `dl.google.com`); CI builds them.

## Unreleased — update from the repository, not from the clone's opinion of it

**Why:** `jarvis-update` reported `✓ updated to 57eb347` twice in a row, half an
hour apart, while `main` moved from `3720b9f` to `cb28253`. The fetch and the
reset both exited zero every time.

Both were working. The clone was checked out on
`claude/project-from-readme-5bucod` — the branch of the session that first built
the project — and `git rev-parse --abbrev-ref HEAD` faithfully returned it, so
the reset went to `origin/claude/project-from-readme-5bucod`, which had not moved
in weeks. The command did exactly what it was told; what it was told came from a
branch name nobody had looked at since the install.

### Fixed

- **The update path trusted the clone's own git config to tell it where to
  update from.** A remote that has drifted — to a fork, an old mirror, a branch
  nobody pushes to — is exactly the failure this command has to survive, and it
  cannot diagnose a setting by asking that same setting. The URL and branch are
  recorded in the env file at install time and `jarvis-update` fetches from them
  directly, resetting to `FETCH_HEAD`. It also prints where it is fetching from
  before it starts, so a wrong answer is visible rather than inferred.
- **`jarvis-status` now opens with the commit the server is running**, because
  "which version is this" had no answer from the server side at all.
- **A URL is never printed with its credentials.** A clone made by hand can carry
  a token in its remote (`https://TOKEN@github.com/...`), and the diagnosis that
  found this bug put a live GitHub token on screen and into a chat log. Anything
  these scripts print strips `user:password@` first.

### Known

- A server installed before this change still has the old `manage.sh`, and the
  old `manage.sh` is what fails to deliver the new one. That one has to be
  broken by hand, once: fetch and reset `/opt/jarvis` explicitly, then rebuild.
  Every update after that repairs itself.

### Tested

- `bash -n` over both changed scripts. The behaviour on the affected server has
  not been observed from here — the next run prints the remote it uses, which is
  what settles it.

## Unreleased — an update you can verify

**Why:** `jarvis-update` printed "✓ updated to 57eb347" and exited zero. That
commit predates a week of work; `main` was at `3720b9f`. Docker then served every
layer from cache, because the source genuinely had not changed, and the operator
was told the update had worked while the server kept running old code — which is
also why the 400 never went away. Separately, the phone could not be told which
APK it was running.

### Fixed

- **`jarvis-update` could not fail visibly.** It fetched with `--quiet`, reset,
  and printed the resulting commit whether or not anything had moved. It now
  records the commit before and after, fetches loudly so a credential or network
  error is the diagnosis rather than a silent no-op, refuses to run on a detached
  HEAD, checks that the reset actually landed on `origin/<branch>`, and says
  plainly when origin had nothing newer — naming the remote URL, because a clone
  pointed somewhere unexpected is the remaining way this happens.
- **Every APK claimed to be the same version.** `versionCode` was the constant 1
  and `versionName` the constant `0.1.0-alpha`. Android compares `versionCode` to
  decide whether an install is an upgrade, and App info showed the same string
  forever, so "did the new APK install?" had no answer — and a build that was in
  fact the old one cost a full round of debugging. Both now carry the CI run
  number. A local build stays at 1 so it can never out-rank a published one.
- **The build was only visible by exporting a report.** The Diagnostics screen
  now opens with the version and build number.

### Not done

- Why that particular server's clone did not advance is still unknown from here.
  The next run of `jarvis-update` answers it: either it moves, or it names the
  remote it is actually pointed at.

### Tested

- `go test ./...` green; 77 Kotlin tests across the pure-JVM modules; `bash -n`
  over the changed shell script.
- The Android modules are not compiled here (this environment's network policy
  blocks `dl.google.com`); CI builds them.

## Unreleased — the three things the rest of the project stands on

**Why:** a report from daily use, in the user's own order of importance. The
microphone opened and closed every couple of seconds with a sound, forever, and
nothing was ever recognised. Every message came back 400. And the accessibility
service, enabled and switched on, was reported by the phone as "not working
correctly".

### Fixed

- **The noise was ours.** The user described it exactly: a level sliding up, then
  back down, every two seconds. That is the volume panel, and `RecognitionCue`
  was opening it — it muted the system and notification streams around every
  recogniser session to hide the platform's chime, and muting a stream *is* a
  volume change. On a loop that restarts the recogniser every few seconds it did
  not hide a sound, it made one, and the previous release doubled it by adding a
  second window at the end of each session. The class is deleted. A vendor chime
  we cannot silence is quieter than a volume slider we can.
- **The accessibility service was starved at process start.** This process is
  usually started *by the system* — to bind that very service — and
  `Application.onCreate` built the entire dependency graph first, on the main
  thread: the keystore, the database, the HTTP client, every tool. A service that
  takes too long to connect is one the phone reports as broken while its switch
  still reads as on. The graph is built on first use now: the activity opening,
  or the wake-word service actually starting. `onCreate` assigns two lambdas.
- **The service also asked for more than it used.** It subscribed to view-clicked
  and view-focused events nothing handled, and to `flagRetrieveInteractiveWindows`
  although the controller only ever reads `rootInActiveWindow`. Its coalescing
  window was 200ms, which wakes a service for practically every animation frame in
  every app on the phone; it is 500ms now, still well inside the agent's own
  settle time.
- **400 said nothing useful.** It has one cause in practice — the deployed server
  is older than the app and rejects a field it does not know — so it now says so,
  and names `jarvis-update` as the fix, instead of printing a number that sends
  people looking at the phone.

### Not done

- The recogniser's own chime, where a device plays one, is untouched. Suppressing
  it is what caused this, and the honest fix is not to restart the recogniser
  every few seconds at all — a keyword model that runs on the device, which
  `WakeWordDetector` stays an interface for.
- Whether the accessibility service now survives has not been observed on a
  phone. Vendor battery policy can kill the process regardless of how cheap its
  startup is; that part is outside the app.

### Tested

- `go test ./...` green. 77 Kotlin tests across the pure-JVM modules, one new:
  a 400 is reported as an out-of-date server rather than a status code.
- The Android modules are not compiled here (this environment's network policy
  blocks `dl.google.com`); CI builds them.

## Unreleased — a newer app must not brick against an older server

**Why:** the new APK answered every message with "Сервер ответил ошибкой 400",
and the wake word chimed every few seconds without ever recognising a word.

### Fixed

- **400 on every turn.** `decodeJSON` called `DisallowUnknownFields`, and the
  APK had gained two fields the deployed server did not know
  (`transcript_alternatives`, `device_context`). The phone and the server update
  separately — the APK when the user installs it, the server when the operator
  runs `jarvis-update` — so a newer app against an older server is not an edge
  case, it is every upgrade until the two catch up. Unknown fields are skipped
  now. Catching our own typos is not worth a dead install, and the error the
  user saw pointed nowhere near the cause.
- **Recognition gave nothing on a weak connection.** Preferring the online model
  was right for accuracy and wrong as an absolute: at a few kilobytes a second
  every session died on the network, and each death was another chime. A session
  lost to the network is now retried once against the on-device model. Only
  network failures fall back — "I didn't catch that" means the recogniser worked.
- **The wake word chimed forever.** A failing session backed off to fifteen
  seconds and retried without limit, so a phone that could not recognise anything
  kept opening the microphone four times a minute for as long as it was switched
  on. Six failures in a row now ends the loop, gives the microphone back and
  tells the user why, and the ceiling between attempts is sixty seconds.
- **The closing chime was never muted.** `RecognitionCue` covered only the first
  moment of a session, but ending one chimes on many devices too. Both ends get a
  window now, without holding the streams muted for the whole session — that
  would swallow the user's own notification sounds for as long as the wake word
  is on.

### Not done

- A device that chimes through the music stream still chimes: that stream also
  carries the user's audio and JARVIS's own voice, and muting it every few
  seconds would be worse than the beep. The real fix is a keyword model in the
  audio chip rather than restarting the platform recogniser, which an installed
  app cannot reach — `WakeWordDetector` stays an interface for the day it can.
- Offline recognition needs the language pack installed on the phone. If it is
  not, the fallback has nothing to fall back to.

### Tested

- `go test ./...` green, with two new tests over the decoder: a field from a
  newer client is ignored, a malformed body is still a 400.
- 76 Kotlin tests across the pure-JVM modules, unchanged.
- The Android modules are not compiled here (this environment's network policy
  blocks `dl.google.com`); CI builds them.

## Unreleased — answers to its name, finishes the job, sounds like a person

**Why:** four things reported from daily use. Saying "Jarvis" produced silence,
so there was no way to tell it had heard. A typed "открой телеграм" worked, but
"open Telegram, find Aziz, write to him" never got past the first step. The
replies read like a status log. And the wake word fired during conversations
*about* JARVIS, with a chime.

### Fixed

- **Being called by name gets an answer.** A bare wake word opened the
  microphone silently, which is indistinguishable from not having been heard —
  so the user said the name again, and that second attempt became the command.
  JARVIS now speaks a short greeting, waits for it to finish, and only then
  opens the microphone. The greeting is one of five per language rather than a
  fixed sentence: it is the line heard most often in a day.
- **Multi-step requests run to the end.** Three things stopped them:
  - the screen was re-read only after an action that *succeeded* and claimed to
    change it, so step three was planned against the screen from step one — a
    tap that missed left the agent blind, which is exactly when it needs to look;
  - the step limit was 8, and open → read → search → type → read → tap → tap →
    type → send is nine before anything goes wrong;
  - the time budget was 90s, which ran out around step six regardless.
    Now: re-read after every round, 16 steps, 180s.
- **A typed search could not be submitted.** There was no way to press the
  keyboard's Search/Send key, so "find Aziz in Telegram" could reach the typing
  step and go no further. New `press_enter` tool over `ACTION_IME_ENTER`, with a
  clear failure that tells the agent to tap the visible button instead.
- **The chosen tone never reached the model.** Style and verbosity rode along
  with the memory block, which is null until the user approves a memory — so on
  a fresh install, which is everyone at first, the model was never told. They
  are in the per-turn device context now.
- **The wake word fired mid-sentence.** It matched in the first three words;
  talking *about* JARVIS to someone else would set it off. Two words now, which
  still covers "эй, джарвис" and drops "а что там джарвис умеет".

### Changed

- The system prompt gained a section on finishing a task — the usual shape of a
  multi-step request, that progress reports are not stopping points, and that
  two or three attempts come before giving up — and its "how you talk" section
  was rewritten: spoken word order, varied acknowledgements, no machinery in the
  answer, no opening apologies, humour allowed when it is quick.
- Speech recognition allows all three launch languages in one utterance on
  Android 14+ (`EXTRA_ENABLE_LANGUAGE_SWITCH`, high precision), instead of being
  pinned to the assistant's language. The previous
  `EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE` is gone: it forced every utterance into
  one language, which is the opposite of what a trilingual user needs.
- The wake-word notification is as quiet as Android permits: `IMPORTANCE_MIN`,
  silent, no badge, no lights, no vibration.

### Not done

- The background notification cannot be removed. Android will not let an app
  hold the microphone without one, and it should not; the above is the quietest
  it is allowed to be.
- The recogniser's own start-of-session chime is still only partly suppressed —
  `RecognitionCue` mutes the system and notification streams, which does not
  work on every vendor. A device that chimes through the music stream still
  chimes.
- Models are unchanged and deliberately mid-tier: haiku-4-5 for small talk,
  sonnet-5 for commands and vision.

### Tested

- `go test ./...` green.
- 76 Kotlin tests across the pure-JVM modules, 5 new: a ten-step request running
  to completion rather than hitting the limit, the screen re-read after a failed
  tap, and three over wake-word position.
- Not compiled here: the Android modules. This environment's network policy
  blocks `dl.google.com`, so the Android Gradle plugin cannot be fetched. CI
  builds them.
- Nothing here has been run on a phone.

## Unreleased — JARVIS understands what was said

**Why:** a conversation on real hardware went: "открой телеграм" → "Похоже,
Telegram открылся, но я не могу подтвердить, что это сработало корректно";
"accreditation" → an offer to open Telegram again; "private" → "Сейчас на экране
всё ещё JARVIS". Three separate defects, each of which on its own makes the
assistant look like it is not listening.

### Fixed

- **No action could ever be verified.** The loop decided whether a screen-changing
  action had worked with `uiObserver.isConnected && result.verified`, and every
  tool with an `OBSERVE_SCREEN` policy sets `verified = false` on purpose — that
  flag is how a tool says "ask the screen instead". The conjunction was therefore
  false for every action JARVIS can take, so the model was told that nothing it
  did had worked and hedged about all of it. A new `ScreenVerifier` looks:
  it waits for the screen to settle, compares the foreground package with the one
  the tool targeted, and reports both the verdict and the evidence
  ("Telegram is in the foreground"), which is what the model then says out loud.
  A launcher activity in a sibling package counts as the same app; our own window
  in front is named as the failure it is.
- **JARVIS read its own window as a failed launch.** Screen context is now
  labelled when the foreground app is JARVIS itself, so the user typing their
  next message is no longer evidence that the last action failed.
- **Misheard speech was answered literally.** The recogniser ranks its guesses
  and only the top one was kept, so a Russian command transcribed as
  "accreditation" arrived with no way back. All the rankings now travel with the
  transcript to the model, which is told the input came through a recogniser and
  how to read it by sound. Recognition also asks for the language explicitly via
  `EXTRA_LANGUAGE_PREFERENCE`, allows longer pauses mid-sentence, and no longer
  prefers the on-device model by default — its failure mode is a confident word
  from the wrong language rather than a refusal.

### Changed

- `ModelRouter` no longer treats short requests as easy. Length predicted nothing
  except that real commands, which are nearly all short, got the weakest model.
  Anything that might be a request now gets the reasoning model; the cheap model
  keeps greetings and small talk, and an utterance the recogniser was unsure
  about is always worth the better model.
- The model sees the screen before it decides, not only afterwards, so "нажми
  отправить" no longer costs a round trip to discover what is on the display.
- `PrivacySettings.minimiseDataSentToCloud` does something for the first time: it
  had a switch in the privacy screen and no effect anywhere. With it on (the
  default) a turn that has not acted yet sends only which app is in front, not
  what is written on it.
- The system prompt gained the judgement the client cannot encode: how to read a
  misheard word, that a bare app name is a command, that greetings are answered
  rather than steered back to an earlier task, and that evidence is to be used
  rather than hedged around.
- Per-turn token ceiling raised from 600 to 1200: turns that called several tools
  were being truncated mid-argument-list, which reaches the device as a malformed
  call.

### Not done

- The on-device recogniser is off by default now, which sends more audio to the
  platform's recogniser. It is still a constructor flag, not a user-facing
  setting; making it one needs a voice-settings row and three translations.
- Nothing here was run on a phone yet.

### Tested

- `go test ./...` green, including the system-prompt contract, which now also
  requires the recogniser rule.
- 36 Kotlin tests in `core:ai`, of which 12 are new: seven over `ScreenVerifier`
  (foreground match, sibling package, wrong app, our own window, unreadable
  screen, a tap verified by movement, a tap that changed nothing) and five over
  the loop and router (a confirmed launch reported as verified with its evidence,
  the screen present on the first turn, our window labelled as ours, alternatives
  reaching the model on the reasoning tier, the privacy setting withholding
  screen contents).
- The Android modules were not compiled here: this environment's network policy
  blocks `dl.google.com`, so the Android Gradle plugin cannot be fetched. CI
  builds them.

## Unreleased — the app says what actually went wrong

**Why:** the first run on real hardware answered "Не удалось связаться с сервером"
to every message. That sentence was produced for a network failure, an expired
session, a spent quota and a provider outage alike, so it pointed at the one
cause that happened not to apply and gave the user nothing to act on.

### Fixed

- `BackendAssistantGateway` translates the backend's status codes into typed
  failures instead of handing the agent loop a raw `HttpException`: 401 is a
  missing session, 429 a spent quota, 502 a backend whose AI provider is down,
  anything else a server error carrying its number. Only a real `IOException`
  now means "unreachable".
- The agent loop renders each of those as its own sentence, in all three
  languages. A signed-out user is told to sign in rather than to check their
  connection.

### Tested

- `go test ./...` unchanged; 5 new Kotlin tests over the translation, one per
  failure kind, asserting the message id and — for a server error — that the
  status code reaches the string.
- Not verified on the device yet: that is the next run.

## Unreleased — a choice of model vendor

**Why:** the backend spoke only the OpenAI chat-completions protocol, so the
model was effectively fixed at install time. A phone assistant makes one small
call per turn, thousands of times a day, which makes the cheap tier the model
that matters, and it should be possible to pick the vendor for it.

### Added

- `internal/ai/anthropic.go` — the Messages API through the official Go SDK,
  behind the same `Provider` interface the OpenAI-compatible client satisfies.
  It maps the system turns into the `system` field, tool definitions into
  `tools`, a screenshot's data URL into a base64 image block, and `tool_use`
  blocks back into the tool calls the device already understands. Cached input
  tokens are counted as input, so the panel's estimate is an upper bound rather
  than an undercount.
- `JARVIS_AI_PROVIDER`, `JARVIS_ANTHROPIC_API_KEY` and
  `JARVIS_ANTHROPIC_BASE_URL`. An empty provider picks Anthropic when its key is
  present and OpenAI otherwise; naming a provider whose key is missing is left
  as chosen, and the server reports itself unconfigured rather than quietly
  billing the other account.
- Per-provider model defaults: `claude-haiku-4-5` / `claude-sonnet-5` /
  `claude-sonnet-5`, or `gpt-4o-mini` / `gpt-4o` / `gpt-4o`. Naming any tier
  overrides only that tier.

### Changed

- `deploy/docker-compose.prod.yml` passes the provider, both keys, both base
  URLs and the three model names. Before this it passed the key alone, so a
  deployment could not change model without a new image.
- `deploy/install.sh` asks one question for either vendor and reads the shape of
  the answer: `sk-ant-` is Anthropic, `sk-` is OpenAI.

### Fixed

- Re-running `deploy/install.sh` asked for the AI key again and wrote an empty
  value when the answer was empty, wiping a working key. It now reuses what is
  already in `deploy/.env`, as it always did for the database password and the
  signing secret.

### Not done

- No streaming, no extended thinking, no server-side tools. The agent loop sends
  one request per step and waits, which is what the device expects.
- The estimator holds list prices for five models; anything else reports zero.

### Tested

- `go test ./...` — 5 new tests over the Anthropic translation (system turns,
  screenshot blocks, tool schemas, tool-use and usage decoding, missing key) and
  5 over provider resolution and model defaults.
- `shellcheck deploy/install.sh`.
- Not tested against the live Anthropic API from here: no key in this
  environment. The translation is covered by decoding a recorded response shape.

## Unreleased — staged install

**Why:** setting a server up happens in stages — get it running, add the domain,
add the AI key — but the server refused to start without a provider key, so the
first stage was impossible.

### Changed

- A missing `JARVIS_OPENAI_API_KEY` is now a startup warning, not a fatal error.
  Accounts, the operator panel and the health check work; assistant requests
  answer 502 "provider unavailable", which they already did honestly when the
  provider was unreachable. The installer accepts an empty answer and says what
  it means.

## Unreleased — private repository access

**Why:** the repository is private, so the server could not clone it at all —
and the obvious shortcut, a classic personal access token, hands a machine write
access to every repository its owner has.

### Added

- **`deploy/setup-deploy-key.sh`** — generates an ed25519 key on the server,
  prints the public half to paste into GitHub as a read-only deploy key,
  configures a `github-jarvis` SSH alias that cannot interfere with other GitHub
  access on that machine, and verifies GitHub accepts it.
- **Three ways for the installer to get the code**, in order of preference:
  run it from a clone you made yourself (it detects that and installs in place);
  a deploy key (`/root/.ssh/jarvis_deploy`, persisted as `core.sshCommand` so
  updates keep working); or a token read from a root-only file via
  `JARVIS_TOKEN_FILE`. A token is written to a credential file at mode 600 and
  referenced by a repository-local helper — never embedded in the remote URL,
  where it would sit in `.git/config` and print in `git remote -v`.
- **`docs/EXISTING_SERVER.md`** gained the private-repository step, including
  why a deploy key beats a token and how to scope a fine-grained token if one is
  used anyway.
- **`SECURITY.md`** now states the rule: servers get deploy keys; a credential
  that has been pasted into a chat is compromised and must be revoked.

### Tests performed

- Running the installer from inside a hand-made clone: it installed in place
  rather than re-cloning.
- Token path: the clone succeeded, `credential.helper` pointed at the root-only
  file, the token appeared nowhere under `.git`, the remote URL stayed clean,
  and `git fetch` still authenticated afterwards.

## Unreleased — installing next to other projects

**Why:** the deployment assumed an empty server. On a VPS that already serves
sites, the compose file would have bound ports 80 and 443 and taken them from a
running nginx, and the installer would have enabled a dormant `ufw` — closing
every port the other projects use. Both were real ways to break someone's
working server.

### Fixed

- **Caddy moved behind a compose profile.** Without `--profile standalone` the
  stack claims no public port at all. The backend binds `127.0.0.1:<port>`;
  PostgreSQL and Redis keep no port mapping and stay on the private network.
- **The installer never enables a firewall.** It adds rules only when `ufw` is
  already active, and when it finds `ufw` installed but inactive it says why it
  is leaving it alone.

### Added

- **`deploy/survey.sh`** — a read-only audit to run before installing anything:
  listening ports and their processes, who owns 80/443, Docker containers and
  their bindings, existing Let's Encrypt certificates and expiry dates,
  nginx/Apache sites, firewall state, and free ports to use. It changes nothing.
- **Proxy mode.** When 80/443 are busy the installer detects it, picks a free
  loopback port, skips ACME and DuckDNS entirely, and prints the nginx (or
  Apache) server block plus the `certbot` command so the existing ACME client —
  not a second one — issues the certificate. Without a way to check ports at all,
  it assumes they are taken rather than risk a conflict.
- **`docs/EXISTING_SERVER.md`** — the whole path from a Termux SSH session:
  survey, install, verify the port is not publicly reachable, add the vhost,
  certbot, day-to-day commands, complete removal, and troubleshooting.

### Tests performed

- The installer was run end to end in all three modes against stubbed
  `ss`/`docker`/`apt-get`/`ufw`/`curl`: with nginx holding 80/443 it chose proxy
  mode, picked 8100, left the firewall alone and emitted the nginx recipe; with
  the ports free it used `--profile standalone`; with no port-checking tool
  available at all it fell back to proxy mode. `survey.sh` was run against this
  container and reported its real ports, Docker version and free ports.

## Unreleased — HTTPS without a domain

**Why:** an APK cannot talk to a plain-HTTP backend — Android has blocked
cleartext since version 9 — and a rented VPS starts life with an IP address and
no name. The deployment path assumed a domain existed.

### Added

- **IP-address mode.** Answer the installer's first question with an IP instead
  of a domain and it switches strategy: `deploy/Caddyfile.ip` serves HTTPS with a
  certificate from Caddy's own authority, and exports that authority to
  `/opt/jarvis/jarvis-ca.crt` and to `http://<ip>/jarvis-ca.crt` so a phone can
  install it. Detection is automatic; no extra flag on the server side.
- **`JARVIS_ALLOW_USER_CA=true`** selects an APK that also trusts CAs installed
  by the phone's owner — `res/xml/network_security_config_user_ca.xml` — which
  is what makes the domain-less backend work. The default build trusts only the
  system store, and both configs forbid cleartext explicitly.
- **`docs/DEPLOYMENT.md`** gained a "Running with no domain at all" section with
  a side-by-side of what the shortcut costs: an extra step per phone, a standing
  Android warning, a weaker trust model, and a reissue whenever the IP changes.

### Changed

- `JARVIS_DOMAIN` became `JARVIS_SITE_ADDRESS`, since it is now either a name or
  an address, and the compose file mounts whichever Caddyfile matches.

### Limitations

- The Android side of this was not compiled, like the rest of the app. The
  manifest placeholder and both network security configs were written and read,
  not built.
- Let's Encrypt's short-lived certificates for IP addresses are deliberately not
  used: Caddy's support for that ACME profile is untested here, and promising it
  without having run it would be exactly the kind of claim this project does not
  make.

## Unreleased — operator panel, deployment, distribution

**Why:** the backend had no way to see who uses JARVIS or what it costs, and no
way to be reached over HTTPS — so the APK could not talk to it at all.

### Added

- **`deploy/install.sh`** — one command sets up a bare Debian/Ubuntu VPS:
  Docker, firewall, repository, generated secrets, DuckDNS record, build,
  Caddy certificate and the first admin account. Re-running it keeps the
  secrets and the database it already created, so it is safe as an updater.
- **`deploy/manage.sh`**, installed as `jarvis-status`, `jarvis-logs`,
  `jarvis-update` and `jarvis-backup`: health and certificate expiry, log
  tailing, backup-then-update, `pg_dump` with 14-day retention, and a guarded
  restore.
- **Operator panel** at `/admin` (`backend/internal/adminui`): sign-in with
  bcrypt and a signed, `HttpOnly`/`Secure`/`SameSite=Strict` session cookie;
  CSRF token on every form; sign-in rate limiting; overview of users, active
  users, requests, tokens and spend (today / 30 days / all time); a 14-day spend
  chart; per-user breakdown with share of total cost; and editing of the admin
  username and password, which requires the current password and signs out every
  other session.
  *Modules: `backend/internal/adminui`, `backend/internal/store` (admins, stats),
  migration 0003.*
- **Public download page** at `/` with install instructions and a plain summary
  of what leaves the device (README §71).
- **Deployment** (`deploy/`): Caddy with automatic Let's Encrypt certificates
  plus a production compose file for a VPS, and `fly.toml` for a Fly.io deploy
  that needs no domain of its own. The server now also reads `DATABASE_URL`,
  `REDIS_URL` and `PORT`, which is what makes hosted platforms work unmodified.
- **Docs**: `docs/DEPLOYMENT.md` (free domain, HTTPS, panel, lockout recovery),
  `docs/BUILD_APK.md` (Actions-as-build-server for someone coming from Expo, and
  a local SDK-only path), `docs/WHATS_MISSING.md` (what still blocks a working
  beta, in order).

### Tests performed

- 11 new Go tests for the panel: unauthenticated access, sign-in, wrong password,
  missing CSRF token, credential change with and without the current password,
  session invalidation after a change, forged and expired cookies, bootstrap
  idempotence, and chart geometry. Full Go suite, `go vet` and `gofmt` pass.

### Fixed

- The production compose file and `fly.toml` passed the repository root as the
  Docker build context, but `backend/Dockerfile` copies `go.mod` from the
  context root — the image would have failed to build on the server. The
  context is now `backend/`, and `fly.toml` moved there with it.

### Limitations

- The panel has never been opened in a browser — only exercised through
  `httptest`.
- The installer was exercised end to end against stubbed `docker`, `apt-get`,
  `ufw` and `curl` (clone, secret generation, idempotent re-run, file mode), but
  never on a real VPS: this environment has no Docker daemon and no outbound SSH.
- Nothing has been deployed from here: no account was created on any hosting
  provider, no domain registered and no certificate issued.
- No password-reset email for the admin; recovery is a SQL delete plus a restart
  (documented in `docs/DEPLOYMENT.md`).

## Unreleased — conformance pass against the master AI coding instruction

**Why:** the 92-section engineering contract (`JARVIS_Master_AI_Coding_Instruction`)
was reviewed against the existing code. These are the gaps it exposed.

### Changed

- **Localisation (§42, §60).** Every user-facing string moved into Android
  resources with Uzbek, Russian and English translations. The assistant's own
  sentences — cancellations, failures, confirmation prompts, acknowledgements —
  are no longer English literals in Kotlin: `AgentOutcome.reply` is now an
  `AssistantMessage`, either model text (already in the user's language) or a
  `LocalMessageId` the Android layer renders from resources. Adding a message
  without a translation is now a compile error.
  *Modules: `:domain`, `:core:ai`, `:core:tools`, `:core:voice`, `:core:ui`,
  `:core:permissions`, `:feature:*`, `:app`.*
- **Confirmation prompts** carry the action, not a finished English sentence;
  the "…. Confirm?" template comes from resources. The Confirm and Cancel
  buttons call explicit callbacks instead of sending words through the parser.
  *Modules: `:core:tools`, `:core:voice`, `:feature:assistant`.*
- **Local fast path** no longer claims commands whose result needs
  interpreting (`read_screen`, `take_screenshot`); those go to the model.
  *Module: `:core:ai`.*
- **Room** no longer uses `fallbackToDestructiveMigration()`. A schema change
  must ship a migration rather than deleting what the user asked JARVIS to
  remember (§76). *Modules: `:app`, `:data`.*
- **Backend schema** moved from apply-on-boot to numbered, version-controlled
  migrations with a `schema_migrations` table, applied one transaction each
  (§63, §76). *Module: `backend/internal/store`.*

### Added

- **Execution budget (§28).** One request may occupy the device for 90 seconds;
  past that the loop stops with `BUDGET_EXHAUSTED` and says so.
- **Agent trace (§57).** Request → plan → tool → observation → verification →
  response, redacted at capture, shown on the Diagnostics screen.
- **`find_element` tool (§10).** Checks whether an element is on screen without
  touching it, so preconditions can be verified before acting.
- **Interruption (§67).** "Stop" — in any of the three languages — cancels
  speech, the agent loop and the microphone locally, without a model call.
- **Audio focus (§69).** TTS requests transient ducking focus and returns it,
  and stops when something more important takes the audio.
- **Memory cloud sync.** The privacy toggle now does what it says: local-first,
  opt-in, best-effort mirroring, with pending entries pushed when it is enabled.
  Previously the switch stored a preference that nothing read.
- **`docs/FEATURE_STATUS.md` (§52, §82).** Per-feature status table and the
  environment-blocker report, including the exact commands to run where an
  Android SDK exists.

### Tests performed

- Kotlin: 49 unit tests across `:domain`, `:core:tools`, `:core:ai`,
  `:core:memory`, `:core:common` — all passing. New coverage: model routing,
  registry filtering, UI snapshot compaction, short-term memory, interruption
  parsing.
- Go: full suite, `go vet`, `gofmt` — all passing, including new migration
  tests that fail the build if a migration contains `DROP TABLE`, `DROP COLUMN`
  or `TRUNCATE`.

### Limitations

- Still **no Android compilation and no device run** — see the environment
  blockers in `docs/FEATURE_STATUS.md`.
- Tool descriptions and failure details sent to the model remain in English;
  they are model-facing data, and the model answers in the user's language.
  Localising them would matter only if they were ever spoken verbatim.
- Barge-in (interrupting while JARVIS speaks) needs the microphone open during
  playback; today the user taps or speaks after the sentence.

## 0.1.0-alpha — unreleased

First implementation of the project described in the README.

### Android

- Multi-module Gradle project (`:app`, `:domain`, `:data`, `:core:*`,
  `:feature:*`) that builds from the command line without Android Studio.
- Tool Engine: registry, JSON-schema contracts, argument validation, capability
  gating, confirmation policy, timeouts, redacted audit log.
- Agent loop with local-command fast path, tool execution, screen re-observation,
  failure recovery, step limit and honest failure reporting.
- `AccessibilityService` plus a single `AccessibilityController`: read screen,
  click, long-click, type, scroll, swipe, back/home/recents, screenshot.
- `NotificationListenerService` with an in-memory recent-notification store.
- `VoiceInteractionService`, assistant session, delegating recognition service
  and a microphone foreground service.
- Wake word (local, two-stage), Android speech recognition, Android TTS with
  interruption, queueing and voice selection.
- 24 tools: apps, screen, device, contacts, calls, SMS, notifications, calendar,
  reminders, location, web search, screenshot with vision fallback.
- Compose UI: assistant, conversation, permission center, voice settings, memory,
  connected capabilities, usage, account, privacy, diagnostics.
- Encrypted session storage, log redaction, diagnostics export.

### Backend

- Go service with versioned `/api/v1` API: auth, assistant turn, vision, search,
  memory, usage, config, health.
- PostgreSQL schema applied on boot; optional Redis rate limiting.
- Server-side model routing, usage accounting and daily quotas.
- Memory endpoint refuses credentials, PINs and one-time codes.

### Infrastructure

- GitHub Actions: debug APK on every push, signed release APK/AAB on tags,
  backend build/vet/format/test.
- Release signing material read from GitHub secrets; nothing sensitive in git.

### Known issues

- The Android app has not been compiled or run on a device in this environment
  (no Android SDK available); only the pure-Kotlin modules and the Go backend
  have been built and tested here. See `docs/BUILDING.md`.
- Wake-word detection uses an energy gate plus on-device recognition. It works,
  but a dedicated keyword-spotting model would reduce false positives and
  battery use.
- Cloud speech-to-text is defined by the `SpeechRecognizer` interface but only
  the Android implementation is wired.
- Vendor-specific background-execution behaviour (README §39) has not been
  tested across manufacturers.
