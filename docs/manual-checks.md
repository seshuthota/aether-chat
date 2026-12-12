# Manual checks

Run on the iQOO 13 with the debug build (`./gradlew installDebug`) and again
with the R8 release. Record the SoC temperature before speed checks.

## Fresh install

- [ ] Clear app data; start: Chats is empty, "Download a model"; Library
      shows no models and the disk free space.
- [ ] With no model, New chat opens the Library rather than a broken chat.
- [ ] `adb push` a `.gguf` to `Android/data/dev.aether.chatapp/files/`;
      reopen the app: it appears in the Library and the chat's model list.
- [ ] Push a split `-00001-of-00002.gguf`: it is not offered.

## Library and downloads

- [ ] Catalog shows the six pinned models with family, quant, size and
      backend chips.
- [ ] Download Qwen2.5 0.5B Q4_0 over Wi-Fi; progress in the notification
      and the Library; the file's SHA-256 matches the catalog; the model
      appears and chats.
- [ ] Pause in the notification and in the Library; the `.part` survives;
      Resume continues from the same byte count.
- [ ] Start a 1 GB model, `adb shell am kill dev.aether.chatapp`, reopen:
      WorkManager resumes and the hash still matches.
- [ ] Turn airplane mode on mid-download; the worker fails cleanly and
      Resume still works.
- [ ] Cancel removes the `.part` and the row.
- [ ] Low storage: with less than size + 10% free, the download refuses
      with a readable message.
- [ ] Toggle "Allow downloads on mobile data"; a download starts on
      cellular only with the toggle on.
- [ ] Search "qwen"; open a repo; "Check header" shows family, quant,
      context and backends; an unsupported Q2_K disables Download.
- [ ] Gated model without a token shows the license/token message; saving
      a token in the Library changes the button to "Token ✓"; the token
      survives a restart and is not in plain text (`adb shell run-as ...
      cat files/datastore/app_settings.preferences_pb` if curious).
- [ ] Import a local `.gguf` from Downloads; progress, hash, header facts
      and a chat with it.
- [ ] Delete a model: the file goes, the row goes, the conversation stays.
- [ ] "Free model memory" turns the engine line idle.

## Conversations

- [ ] New chat creates a conversation; the first user text becomes the
      title (40 characters).
- [ ] Send a turn, reopen from Chats after a process kill: messages and
      stats are still there.
- [ ] Multi-turn: the reused count in the stats grows; the reply streams.
- [ ] Stats panel above the composer: tap the header to collapse it to one
      line (speed, tokens, context); the choice survives a restart; tap to
      expand again.
- [ ] Stop mid-reply: the partial reply is kept, marked stopped, and the
      next turn still works.
- [ ] Rotate during a reply: the stream continues and the messages survive.
- [ ] Background the app for 15 minutes: the model is unloaded; reopening
      reloads on the next send.
- [ ] Start a long reasoning reply (LFM3 or Gemma 4 with thinking on), go
      to the home screen, then turn the screen off: after about 10 s a
      "Writing a reply…" notification shows; the reply is complete when
      you come back, and the notification is gone.
- [ ] The same with the notification's Stop: the reply ends, marked
      stopped, and the next turn works.
- [ ] Long conversation: the "older messages are out of the model's
      memory" marker appears; the last user message still fits.
- [ ] Rename and delete a conversation; the model file stays.
- [ ] Long-press a user message: Copy, Edit (edits, truncates the tail,
      replies again), Delete.
- [ ] Long-press an assistant reply: Copy, Regenerate, Delete.
- [ ] Markdown: bold, italic, bullets, numbered lists, inline code, a
      fenced code block with a working Copy button.
- [ ] Markdown (2026-11-12 additions): ask for "a table comparing three
      phones" — columns line up, the header is shaded, a wide table
      scrolls sideways, in light and dark theme; a block quote has its
      bar the full height; a nested list indents; a link opens the
      browser; a table streams in without jumping about.
- [ ] Menu → Share chat: the share sheet opens with the chat as Markdown;
      paste into a notes app keeps the turns, a stopped reply says
      "(stopped)"; the item is greyed out while a reply streams.
- [ ] Drawer search: typing filters to chats whose title or messages
      contain the text, the match in bold; "No chats contain …" for none;
      the clear button brings the dated list back; opening a result ends
      the search. `ChatSearchDaoTest` covers the query itself.

## Agent tools and math (2026-12-03)

The tools and web search landed with unit tests (`AgentTest`,
`NativeToolsTest`) and device tests (`SearchSandboxDeviceTest`,
`EngineApiDeviceTest`), all passing on the iQOO 13 on 2026-12-03. Not yet
checked by hand in a real chat:

- [ ] run_code: ask for something that needs a script; the code runs in
      the sandbox and the result comes back into the reply.
- [ ] Web search: the Allow/Deny card shows before a search; Deny stops
      it cleanly, Allow runs it with the Tavily key.
- [ ] Stop during a search ends it, and the next turn works.
- [ ] Tool results are collapsed by default and expand on tap.
- [ ] Math: inline and display formulas render in replies, in light and
      dark theme, and while streaming.

## Talk (M6)

Import the four files first (Talk → accept the license → Import files,
all four at once). Every file should show "The tested build". Use wired
or USB-C headphones unless a check says otherwise. Record the SoC
temperature before and after each talk. Each ended talk shows up under
History.

Talks (T4):

- [ ] No headphones: Start is disabled and the line says to plug them in.
      Plug them in and Start enables with the headset's name.
- [ ] First Start asks for the microphone. Deny it: there is a message and
      no talk. Allow it: the talk opens ("Opening", then "Listening").
- [ ] A three-question talk (for example: the capital of Australia, then
      two follow-ups). The captions follow the speech, and the time-left
      bar moves at about 25 positions a second.
- [ ] Speak at length: the model murmurs ("mm-hm" chips) and does not
      take the turn.
- [ ] Talk over the model mid-answer. It should yield on its own; the app
      does not cut it off. Write down whether it yields.
- [ ] Stay silent for a minute: no reply and no failure. "Listening"
      stays up and the late-step count stays low.
- [ ] Let a 4096 talk run to the end: the end card says "The talk reached
      its length" and points to Talk settings.
- [ ] The screen stays on during a talk and may sleep after it ends.
- [ ] Chat while a talk is running: the chat says Talk is using the
      engine. After the talk, the chat's model loads again on the next
      message.

Life on a phone (T5):

- [ ] Unplug the headphones mid-talk: the talk ends with "The headphones
      were removed.", and nothing comes out of the speaker.
- [ ] Plug headphones in during a speaker talk: the talk goes on, on
      the speaker, until it ends.
      2026-12-11: Bluetooth buds connected mid-talk: the talk stayed on
      the speaker until stopped. Wired or USB still to try.
- [ ] A talk keeps the output it began on. Wired talk: connect Bluetooth
      buds, then disconnect them: the talk stays on the wired ones.
      Bluetooth talk (debug switch): plug wired headphones in, then pull
      them out: the talk stays on Bluetooth. Then remove the talk's own
      headphones: it ends with "The headphones were removed." and nothing
      comes out of the speaker.
- [x] A talk on the phone's speaker (no headphones): the bottom bar says
      "Phone speaker and microphone". Talk at normal volume: the model
      answers you and does not answer its own voice. Write down whether
      it ever hears itself, and at what volume. After the talk, music
      plays at its usual volume (communication mode was left).
      2026-12-11, iQOO 13 (Bluetooth buds connected, so also the
      Bluetooth-to-speaker fallback): worked fine by ear. 69 s on the
      GPU, 3 turns, 29 late steps (3.4 %), step 54.6 ms average,
      2 underruns; the microphone opened as VOICE_COMMUNICATION and
      communication mode was left at the end.
- [ ] An incoming call (focus loss) ends the talk with "Interrupted by a
      call or another app."
- [ ] Another app starts playing audio (music, a video): the talk ends
      the same way.
- [ ] Revoke the microphone in system settings during a talk. Android
      restarts the app. Write down what the app shows on return; the
      talk is lost and is not in History.
- [ ] Swipe the app away from Recents during a talk: the notification
      goes away, the talk ends as stopped, and History has it.
- [ ] The notification's Stop ends the talk.
- [ ] **Measure:** a 2-minute talk on a cool phone, then again after 10
      minutes of talks. Record the real-time factor, late steps,
      underruns, microphone drops, battery % per minute, and the
      temperature and clock caps. Compare with D6 (1.2–1.8x). Record the
      results in `docs/talk.md` and the raw runs in
      `../Aether/results/lfm3-duplex/`.
- [ ] **Screen off:** lock the phone during a talk (the service keeps it
      running). If late steps go past 5%, the screen must stay on: say so
      in the notification and the README.
- [ ] **Bluetooth:** with only a Bluetooth headset connected, Start is
      disabled with "Bluetooth headsets are not supported yet". Measure
      (on a build with the check lifted) the turn latency over A2DP and
      whether the input switches to SCO. Enable it only if the numbers hold up.
- [ ] **8192 context:** a 5-minute talk with Talk settings → 8192. Check
      late steps past position 6000. Keep the option only if a hot phone
      stays under 5% late.

History and recording (T6):

- [ ] History lists each talk with its date, length, end reason, answers
      and murmurs. Opening one shows its turns; Delete asks first, then
      removes it.
- [ ] Turn on "Keep the audio" in Talk settings, talk, then open the
      talk in History: Share sends a stereo 24 kHz WAV (you on the left, the model
      on the right) whose replies line up with your questions. Deleting
      the talk deletes the file.
- [ ] Update from a build before Talk: old chats are still there (Room
      3 → 4) and History is empty.

Release (T7):

- [ ] An R8 release build: a full talk works (Duplex and its JNI callback
      survive shrinking), and so do the import and History.

## MiniCPM5 (M7, docs/moe.md)

Battery saver off, or every speed is a fraction of the real one.

- [ ] Catalog → MiniCPM5 15B A2.5B → Download on Wi-Fi (about 17 GB on the
      phone in all). Two downloads show: the model (9.1 GB) and its
      predictor (35 MB). Pause and resume the model once.
- [ ] When the model is in, its row shows the expert pack being built (about
      15 s, also as a notification), then "Expert pack ready" and
      "Predictor ready".
- [ ] First chat: it loads in about a second and replies. The stats panel
      shows the expert cache, the share found in memory and MB read per
      token. The screen stays on while it writes, and may turn off after.
- [ ] Thinking on, off and on the model's default. On: the chat says
      "Loading…", "Reading your message…", then "Thinking · 12 s" over the
      last lines of the thinking as it is written; with the answer it folds
      to "Thought for 12 s". A tap opens all of it, also after a restart.
      (Done 2026-12-12 in the release build with MiniCPM5 and Gemma 4; LFM3,
      Qwen3 and a reply that uses tools are still to try.)
- [ ] A long prompt (attach a text file of a few pages).
- [ ] Chat settings: the expert cache at 2, 3 and 3.5 GB changes the panel
      and the speed; there is no GPU or DSP choice.
- [ ] Press the power button during a reply: it goes on, much slower.
- [ ] Open a heavy app (a game, the camera) during and after a reply, then
      come back: the chat is there; the model may need loading again.
- [ ] Cancel the model's download halfway: its predictor goes too.
- [ ] Delete the model: the dialog names all three files and about 17 GB
      comes back.
- [ ] Update from a build before M7: chats and settings are still there
      (Room 4 → 5).

## Settings

- [ ] Backend CPU/GPU/DSP: each loads and replies; a backend that refuses
      falls back to CPU with a notice (once a model that refuses is found).
- [ ] Cores `2-7`; context length; system prompt; temperature/top-p;
      longest reply (a fixed value, or unlimited); thinking (family / off /
      on); prompt lookup; fixed seed.
- [ ] "Unlimited reply": a reply runs until the model ends it or the
      context fills, and the fixed field is disabled while it is on.
- [ ] LFM3 defaults to family sampling (temperature 0.1, family top-k).
- [ ] "Measure" loads CPU/GPU/DSP and shows load time and decode tok/s;
      record them in `docs/backends.md`.
- [ ] "Unload" frees the session.

## Release

- [ ] `keystore.properties` (not committed) makes a signed release; without
      it the build is debug-signed.
- [ ] R8 release: catalog, search, import, download, chat, rename/delete,
      Markdown and settings all work.
- [ ] Record the app speeds next to the engine's numbers for the same model
      in `../Aether/results/release/`.

## Known gaps

- A reply still generating when Android force-stops the process is saved up
  to the last 500 ms and marked stopped on the next open. While the app is
  backgrounded or the screen is off, `ReplyService` keeps it running.
- The engine has no unlimited `max_tokens`: the app sends the room the
  prompt leaves behind, and generation still stops at the context.
- The per-model context cap is 8192 tokens, or 4096 for a model over 2 GB
  on an 8 GB phone: a conservative size/RAM cap, not a per-layer KV
  calculation. New models default to 4096. A mixture of experts (MiniCPM5)
  may go to 8192: it holds a fixed cache, not its file.
